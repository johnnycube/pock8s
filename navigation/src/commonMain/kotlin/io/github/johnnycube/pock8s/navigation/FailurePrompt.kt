package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure

/**
 * Opens the screen that resolves a cluster screen's failure ([Route.resolving]): the login on `LoginRequired` and
 * `ConsentRequired`, the server trust on `CaChanged` and `TlsUntrusted`. A cluster screen's ViewModel owns one and
 * reports what it shows: [failed] for every failure state, [recovered] when data is on screen again.
 *
 * Once per occurrence: the first failure that needs a screen drills it; after the user backs out without resolving it,
 * the same failure does not drill it again, so Back never bounces into the login. The screen then offers the same
 * route as its action. Data in between, or a failure that needs the other screen, is a new occurrence. Only a cluster
 * screen of the same cluster on top of the stack drills, so a screen that is still subscribed for a few seconds after
 * the user left it does not pull the user back.
 */
class FailurePrompt(private val navigator: Navigator) {
    private var prompted: Route? = null

    fun failed(cluster: ClusterId, failure: KubeFailure) {
        val route = Route.resolving(cluster, failure) ?: return
        if (route == prompted) return
        val top = navigator.stack.value.top
        val showsCluster = top is Route.ResourceList || top is Route.Detail || top is Route.Events || top is Route.Logs ||
            top is Route.Access || top is Route.Terminal || top is Route.PortForward || top is Route.Edit ||
            top is Route.Apply || top is Route.HelmReleases || top is Route.HelmRelease
        val onScreen = showsCluster && (top as ClusterRoute).cluster == cluster
        if (!onScreen) return
        prompted = route
        navigator.drill(route)
    }

    fun recovered() {
        prompted = null
    }
}
