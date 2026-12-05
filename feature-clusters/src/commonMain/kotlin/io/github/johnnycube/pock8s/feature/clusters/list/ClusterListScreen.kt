package io.github.johnnycube.pock8s.feature.clusters.list

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object ListTags {
    const val ADD = "clusters-add"

    fun row(code: String): String = "clusters-row-$code"
}

/** The configured clusters with their trust at a glance. A row opens the cluster's settings. */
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
    }
}

@Composable
private fun ClusterLine(cluster: ClusterSummary, onClick: () -> Unit) {
    val colors = Pock8sTheme.colors
    val wide = wideLayout()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(ListTags.row(cluster.code))
            .semantics(mergeDescendants = true) {}
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EnvironmentSwatch(cluster.environment, size = 12.dp)
        Text(cluster.code, style = Pock8sTheme.type.code, modifier = Modifier.width(48.dp))
        Column(Modifier.weight(1f)) {
            UntrustedText(cluster.name, style = MaterialTheme.typography.titleMedium)
            UntrustedText(cluster.server, style = Pock8sTheme.type.monoSmall, color = colors.textMuted)
        }
        if (wide) EnvironmentTag(cluster.environment)
        when {
            cluster.insecure -> Mark(Pock8sIcons.Insecure, colors.status(HealthState.WARNING), stringResource(Res.string.insecure), wide)
            cluster.pin != null -> Mark(Pock8sIcons.Lock, colors.status(HealthState.HEALTHY), stringResource(Res.string.list_pinned), wide)
            else -> Mark(Pock8sIcons.LockOpen, colors.textMuted, stringResource(Res.string.list_not_pinned), wide)
        }
        Icon(Pock8sIcons.ChevronRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Mark(icon: ImageVector, tint: Color, text: String, withText: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = if (withText) null else text, tint = tint, modifier = Modifier.size(16.dp))
        if (withText) Text(text, style = MaterialTheme.typography.bodySmall)
    }
}
