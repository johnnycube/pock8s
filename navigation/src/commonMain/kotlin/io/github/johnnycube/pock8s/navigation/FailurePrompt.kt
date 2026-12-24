package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure

/**
 * Opens the screen that resolves a cluster screen's failure ([Route.resolving]): the login on `LoginRequired` and
 * `ConsentRequired`, the server trust on `CaChanged` and `TlsUntrusted`, the missing credential on
 * `CredentialMissing`. Not the phone's prompt on `ClientKeyNeedsAuthentication`: only a tap opens that. A cluster screen's ViewModel owns one and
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
        // It would put the system's prompt over the screen unasked.
        if (route is Route.ConfirmIdentity) return
        if (route == prompted) return
        if (!showsCluster(navigator.stack.value.top, cluster)) return
        prompted = route
        navigator.drill(route)
    }

    fun recovered() {
        prompted = null
    }

    companion object {
        /** Whether [route] is a screen of [cluster] that opens the screen resolving its failure, the ones that drill. */
        fun showsCluster(route: Route, cluster: ClusterId): Boolean {
            val drills = route is Route.ResourceList || route is Route.Detail || route is Route.Events || route is Route.Logs ||
                route is Route.Access || route is Route.Terminal || route is Route.PortForward || route is Route.Edit ||
                route is Route.Apply || route is Route.HelmReleases || route is Route.HelmRelease
            return drills && (route as ClusterRoute).cluster == cluster
        }
    }
}
