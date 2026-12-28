package io.github.johnnycube.pock8s.feature.clusters.list

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterPage
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.wideLayout
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.insecure
import io.github.johnnycube.pock8s.feature.clusters.resources.list_add
import io.github.johnnycube.pock8s.feature.clusters.resources.list_empty
import io.github.johnnycube.pock8s.feature.clusters.resources.list_not_pinned
import io.github.johnnycube.pock8s.feature.clusters.resources.list_pinned
import io.github.johnnycube.pock8s.feature.clusters.resources.list_title
import io.github.johnnycube.pock8s.ui.context.DemoMark
import io.github.johnnycube.pock8s.ui.context.TryDemo
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object ListTags {
    const val ADD = "clusters-add"

    fun row(code: String): String = "clusters-row-$code"
}

/** The configured clusters with their trust at a glance; the demo cluster has no server to trust. A row opens the cluster's settings. */
@Composable
fun ClusterListScreen(state: ClusterListState, onIntent: (ClusterListIntent) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    ClusterPage(stringResource(Res.string.list_title), onBack = onBack, modifier = modifier) {
        if (state.loaded && state.clusters.isEmpty()) {
            Text(stringResource(Res.string.list_empty), style = MaterialTheme.typography.bodyLarge)
        }
        Column {
            state.clusters.forEach { cluster ->
                ClusterLine(cluster) { onIntent(ClusterListIntent.Open(cluster.id)) }
                HorizontalDivider(color = Pock8sTheme.colors.line)
            }
        }
        PrimaryButton(
            stringResource(Res.string.list_add),
            onClick = { onIntent(ClusterListIntent.Add) },
            modifier = Modifier.testTag(ListTags.ADD),
        )
        if (state.loaded && state.clusters.isEmpty()) {
            TryDemo(state.demoFailed, { onIntent(ClusterListIntent.TryDemo) }, explained = true)
        }
    }
}

@Composable
private fun ClusterLine(cluster: ClusterSummary, onClick: () -> Unit) {
    val colors = Pock8sTheme.colors
    val wide = wideLayout()
    val large = largeFont()
    // At a large font size a line holds too little to tell two clusters apart, so both wrap, as names do in the lists.
    val lines = if (large) NAME_LINES else 1
    val server = @Composable {
        UntrustedText(
            cluster.server,
            style = Pock8sTheme.type.monoSmall,
            color = colors.textMuted,
            maxLines = lines,
            softBreakAfter = if (large) "." else "",
        )
    }
    val name = @Composable {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            UntrustedText(cluster.name, style = MaterialTheme.typography.titleMedium, maxLines = lines)
            if (cluster.demo) DemoMark()
        }
    }
    val environment = @Composable {
        Text(environmentName(cluster.environment), style = MaterialTheme.typography.labelMedium, color = colors.text)
    }
    // On a phone in large text the name has a line of its own, and the mark stands beside the environment.
    val stacked = large && !wide
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(ListTags.row(cluster.code))
            .focusReturnsHere(ListTags.row(cluster.code))
            .semantics(mergeDescendants = true) {}
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Named by the word: under the name, or beside it where the window is wide.
            EnvironmentSwatch(cluster.environment, size = 12.dp.scaledLikeText(), named = false)
            Text(cluster.code, style = Pock8sTheme.type.code, maxLines = 1, softWrap = false, modifier = Modifier.widthIn(min = 48.dp))
            Column(Modifier.weight(1f)) {
                if (!stacked) name()
                if (!large) {
                    if (!wide) environment()
                    if (!cluster.demo) server()
                }
            }
            if (wide) EnvironmentTag(cluster.environment, ownStop = false)
            if (!stacked && !cluster.demo) ConnectionMark(cluster, wide)
            Icon(
                Pock8sIcons.ChevronRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp.scaledLikeText()),
            )
        }
        // Beside the code and the icons they would break, a server after every eight characters.
        if (stacked) {
            name()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                environment()
                if (!cluster.demo) ConnectionMark(cluster, wide)
            }
        }
        if (large && !cluster.demo) server()
    }
}

/** How the server is checked, with words beside the icon where there is room. */
@Composable
private fun ConnectionMark(cluster: ClusterSummary, wide: Boolean) {
    val colors = Pock8sTheme.colors
    when {
        cluster.insecure -> Mark(Pock8sIcons.Insecure, colors.status(HealthState.WARNING), stringResource(Res.string.insecure), wide)
        cluster.pin != null -> Mark(Pock8sIcons.Lock, colors.status(HealthState.HEALTHY), stringResource(Res.string.list_pinned), wide)
        else -> Mark(Pock8sIcons.LockOpen, colors.textMuted, stringResource(Res.string.list_not_pinned), wide)
    }
}

@Composable
private fun Mark(icon: ImageVector, tint: Color, text: String, withText: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = if (withText) null else text, tint = tint, modifier = Modifier.size(16.dp.scaledLikeText()))
        if (withText) Text(text, style = MaterialTheme.typography.bodySmall)
    }
}
