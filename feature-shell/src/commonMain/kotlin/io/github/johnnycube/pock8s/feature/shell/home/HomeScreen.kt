package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.shell.ClusterRow
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.home_active
import io.github.johnnycube.pock8s.feature.shell.resources.home_add_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_access
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_environment
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_server
import io.github.johnnycube.pock8s.feature.shell.resources.home_empty_body
import io.github.johnnycube.pock8s.feature.shell.resources.home_empty_title
import io.github.johnnycube.pock8s.feature.shell.resources.home_import
import io.github.johnnycube.pock8s.feature.shell.resources.home_insecure
import io.github.johnnycube.pock8s.feature.shell.resources.home_manage
import io.github.johnnycube.pock8s.feature.shell.resources.home_read_only
import io.github.johnnycube.pock8s.feature.shell.resources.home_title
import io.github.johnnycube.pock8s.feature.shell.resources.home_writable
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object HomeTags {
    const val IMPORT = "home-import"
    const val ADD = "home-add-cluster"
    const val MANAGE = "home-manage-clusters"
    fun cluster(code: String): String = "home-cluster-$code"
}

/**
 * Home of v0.1: the configured clusters, one tap from their last list. The cross-cluster "Needs attention" feed and
 * pinned objects arrive with M7-1. Compact windows show two-line rows; wider ones use the width for more columns
 * (environment, server, access) rather than bigger rows.
 */
@Composable
fun HomeScreen(clusters: List<ClusterRow>, ready: Boolean, onIntent: (ShellIntent) -> Unit, modifier: Modifier = Modifier) {
    if (ready && clusters.isEmpty()) {
        EmptyHome(onIntent, modifier)
        return
    }
    val wide = LocalLayoutClass.current != LayoutClass.COMPACT
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "title") {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(Res.string.home_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(
                    onClick = { onIntent(ShellIntent.Navigate(Route.Clusters)) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(HomeTags.MANAGE),
                ) { Text(stringResource(Res.string.home_manage)) }
                TextButton(
                    onClick = { onIntent(ShellIntent.Navigate(Route.ImportCluster)) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(HomeTags.ADD),
                ) {
                    Icon(Pock8sIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(Res.string.home_add_cluster), modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        if (wide) item(key = "header") { HeaderRow() }
        items(clusters, key = { it.badge.id.value }) { row ->
            ClusterLine(row, wide) { onIntent(ShellIntent.SelectCluster(row.badge.id)) }
            HorizontalDivider(color = Pock8sTheme.colors.line, modifier = Modifier.padding(start = 20.dp))
        }
    }
}

@Composable
private fun HeaderRow() {
    val style = MaterialTheme.typography.labelMedium
    val colour = Pock8sTheme.colors.textMuted
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        Text(stringResource(Res.string.home_column_cluster), style = style, color = colour, modifier = Modifier.weight(1.4f))
        Text(stringResource(Res.string.home_column_environment), style = style, color = colour, modifier = Modifier.weight(0.9f))
        Text(stringResource(Res.string.home_column_server), style = style, color = colour, modifier = Modifier.weight(1.6f))
        Text(stringResource(Res.string.home_column_access), style = style, color = colour, modifier = Modifier.weight(0.9f))
    }
}

@Composable
private fun ClusterLine(row: ClusterRow, wide: Boolean, onClick: () -> Unit) {
    val colors = Pock8sTheme.colors
    val badge = row.badge
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(HomeTags.cluster(badge.code))
            .semantics(mergeDescendants = true) { selected = row.active }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.weight(if (wide) 1.4f else 1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EnvironmentSwatch(badge.environment, size = 12.dp)
            Text(badge.code, style = Pock8sTheme.type.code, modifier = Modifier.width(48.dp))
            Column(Modifier.weight(1f)) {
                UntrustedText(badge.name, style = MaterialTheme.typography.titleMedium)
                if (!wide) UntrustedText(row.server, style = Pock8sTheme.type.monoSmall, color = colors.textMuted)
            }
            if (row.active) Text(stringResource(Res.string.home_active), style = MaterialTheme.typography.labelSmall, color = colors.accent)
        }
        if (wide) {
            Row(Modifier.weight(0.9f)) { EnvironmentTag(badge.environment) }
            UntrustedText(row.server, style = Pock8sTheme.type.monoSmall, color = colors.textMuted, modifier = Modifier.weight(1.6f))
            Row(Modifier.weight(0.9f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AccessMarks(row)
            }
        } else {
            AccessMarks(row, iconsOnly = true)
        }
    }
}

@Composable
private fun AccessMarks(row: ClusterRow, iconsOnly: Boolean = false) {
    val colors = Pock8sTheme.colors
    val readOnly = stringResource(Res.string.home_read_only)
    val insecure = stringResource(Res.string.home_insecure)
    Icon(
        if (row.badge.readOnly) Pock8sIcons.Lock else Pock8sIcons.LockOpen,
        contentDescription = if (iconsOnly && row.badge.readOnly) readOnly else null,
        tint = colors.textMuted,
        modifier = Modifier.size(16.dp),
    )
    if (!iconsOnly) Text(
        if (row.badge.readOnly) readOnly else stringResource(Res.string.home_writable),
        style = MaterialTheme.typography.bodySmall,
    )
    if (row.badge.insecure) {
        Icon(
            Pock8sIcons.Insecure,
            contentDescription = insecure,
            tint = colors.status(HealthState.WARNING),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun EmptyHome(onIntent: (ShellIntent) -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Column(
            Modifier.widthIn(max = Dimensions.ProseMaxWidth).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Pock8sIcons.Cluster, contentDescription = null, tint = Pock8sTheme.colors.textMuted, modifier = Modifier.size(32.dp))
            Text(
                stringResource(Res.string.home_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(Res.string.home_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
            )
            Spacer(Modifier.size(4.dp))
            Button(
                onClick = { onIntent(ShellIntent.Navigate(Route.ImportCluster)) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Pock8sTheme.colors.accent,
                    contentColor = Pock8sTheme.colors.onAccent,
                ),
                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(HomeTags.IMPORT),
            ) {
                Icon(Pock8sIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(Res.string.home_import), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}
