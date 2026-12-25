package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.home_settings
import io.github.johnnycube.pock8s.feature.shell.resources.home_title
import io.github.johnnycube.pock8s.feature.shell.resources.pane_cluster_settings
import io.github.johnnycube.pock8s.feature.shell.resources.pane_confirm_identity
import io.github.johnnycube.pock8s.feature.shell.resources.pane_credential
import io.github.johnnycube.pock8s.feature.shell.resources.pane_descriptors
import io.github.johnnycube.pock8s.feature.shell.resources.pane_edit
import io.github.johnnycube.pock8s.feature.shell.resources.pane_helm_release
import io.github.johnnycube.pock8s.feature.shell.resources.pane_licences
import io.github.johnnycube.pock8s.feature.shell.resources.pane_lock
import io.github.johnnycube.pock8s.feature.shell.resources.pane_login
import io.github.johnnycube.pock8s.feature.shell.resources.pane_logs
import io.github.johnnycube.pock8s.feature.shell.resources.pane_port_forward
import io.github.johnnycube.pock8s.feature.shell.resources.pane_server_trust
import io.github.johnnycube.pock8s.feature.shell.resources.pane_terminal
import io.github.johnnycube.pock8s.feature.shell.resources.pending_access
import io.github.johnnycube.pock8s.feature.shell.resources.pending_activity
import io.github.johnnycube.pock8s.feature.shell.resources.pending_apply
import io.github.johnnycube.pock8s.feature.shell.resources.pending_clusters
import io.github.johnnycube.pock8s.feature.shell.resources.pending_events
import io.github.johnnycube.pock8s.feature.shell.resources.pending_helm
import io.github.johnnycube.pock8s.feature.shell.resources.pending_import
import io.github.johnnycube.pock8s.feature.shell.resources.pending_list
import io.github.johnnycube.pock8s.feature.shell.resources.pending_list_cluster_scoped
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextBarState
import io.github.johnnycube.pock8s.ui.context.namespaceLabel
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import org.jetbrains.compose.resources.stringResource

/**
 * What a screen is called when it comes on the display: the title a screen reader is brought to, unless the screen shows one
 * of its own. The names in it are the cluster's, so they are escaped and cut as on screen.
 */
@Composable
internal fun spokenRouteTitle(route: Route, bar: ContextBarState): String = UntrustedString.of(
    when (route) {
        is Route.Logs -> stringResource(Res.string.pane_logs, routeTitle(route, bar))
        is Route.Terminal -> stringResource(Res.string.pane_terminal, routeTitle(route, bar))
        is Route.PortForward -> stringResource(Res.string.pane_port_forward, routeTitle(route, bar))
        is Route.Edit -> stringResource(Res.string.pane_edit, routeTitle(route, bar))
        is Route.HelmRelease -> stringResource(Res.string.pane_helm_release, route.release)
        is Route.ClusterSettings -> stringResource(Res.string.pane_cluster_settings)
        is Route.ServerTrust -> stringResource(Res.string.pane_server_trust)
        is Route.ClusterLogin -> stringResource(Res.string.pane_login)
        is Route.ConfirmIdentity -> stringResource(Res.string.pane_confirm_identity)
        is Route.ClusterCredential -> stringResource(Res.string.pane_credential)
        else -> routeTitle(route, bar)
    },
).visibleText

/** The route by its object or its screen, as [PendingScreen] shows it. */
@Composable
internal fun routeTitle(route: Route, bar: ContextBarState): String = when (route) {
    is Route.ResourceList -> {
        val kind = bar.kind?.takeIf { it.kind == route.kind }
        val plural = kind?.plural ?: route.kind.kind.lowercase()
        // The bar knows the scope of its own kind once the server's kinds are read; until then it has the chosen namespace.
        // The pods of a node, opened from the list of nodes, are in all namespaces although the nodes are in none.
        val clusterScoped = route.scope == NamespaceScope.ClusterWide || route.kind in GroupKind.CLUSTER_KINDS ||
            (kind != null && bar.namespace == NamespaceScope.ClusterWide)
        if (clusterScoped) {
            stringResource(Res.string.pending_list_cluster_scoped, plural)
        } else {
            stringResource(Res.string.pending_list, plural, namespaceLabel(route.scope))
        }
    }
    is Route.Detail -> "${route.ref.kind.kind.lowercase()}/${route.ref.name}"
    is Route.Logs -> route.target.ref.label
    is Route.Terminal -> "${route.pod.name}/${route.container}"
    is Route.PortForward -> route.ref.label
    is Route.Edit -> route.ref.label
    is Route.Events -> stringResource(Res.string.pending_events)
    is Route.Access -> stringResource(Res.string.pending_access)
    is Route.HelmReleases -> stringResource(Res.string.pending_helm)
    is Route.HelmRelease -> "helm/${route.release}"
    is Route.Apply -> stringResource(Res.string.pending_apply)
    Route.ImportCluster -> stringResource(Res.string.pending_import)
    Route.Clusters, is Route.ClusterSettings, is Route.ServerTrust, is Route.ClusterLogin, is Route.ConfirmIdentity,
    is Route.ClusterCredential,
    -> stringResource(Res.string.pending_clusters)
    Route.Activity -> stringResource(Res.string.pending_activity)
    Route.Home -> stringResource(Res.string.home_title)
    Route.Lock -> stringResource(Res.string.pane_lock)
    Route.Settings -> stringResource(Res.string.home_settings)
    Route.Licences, is Route.LicenceText -> stringResource(Res.string.pane_licences)
    Route.Descriptors -> stringResource(Res.string.pane_descriptors)
}
