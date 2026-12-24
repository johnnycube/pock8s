package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.pending_access
import io.github.johnnycube.pock8s.feature.shell.resources.pending_activity
import io.github.johnnycube.pock8s.feature.shell.resources.pending_apply
import io.github.johnnycube.pock8s.feature.shell.resources.pending_body
import io.github.johnnycube.pock8s.feature.shell.resources.pending_clusters
import io.github.johnnycube.pock8s.feature.shell.resources.pending_events
import io.github.johnnycube.pock8s.feature.shell.resources.pending_helm
import io.github.johnnycube.pock8s.feature.shell.resources.pending_import
import io.github.johnnycube.pock8s.feature.shell.resources.pending_list
import io.github.johnnycube.pock8s.feature.shell.resources.pending_list_cluster_scoped
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextBarState
import io.github.johnnycube.pock8s.ui.context.namespaceLabel
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * Stands in for a route whose feature is built by a later task (resource list, detail, events, import, settings). It
 * names the route it shows, so the shell's navigation is visible and testable before those screens exist.
 */
@Composable
fun PendingScreen(route: Route, bar: ContextBarState, modifier: Modifier = Modifier) {
    val title = when (route) {
        is Route.ResourceList -> {
            val plural = bar.kind?.takeIf { it.kind == route.kind }?.plural ?: route.kind.kind.lowercase()
            if (bar.namespace == NamespaceScope.ClusterWide) {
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
        Route.Home, Route.Lock, Route.Settings, Route.Licences, is Route.LicenceText, Route.Descriptors -> ""
    }
    Column(
        modifier.fillMaxSize().padding(24.dp).widthIn(max = Dimensions.ProseMaxWidth),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        UntrustedText(
            title,
            style = MaterialTheme.typography.titleLarge.merge(Pock8sTheme.type.mono),
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(Res.string.pending_body), style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
    }
}
