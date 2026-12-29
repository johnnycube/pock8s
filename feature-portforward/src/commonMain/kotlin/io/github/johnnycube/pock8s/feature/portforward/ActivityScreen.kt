package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.feature.portforward.generated.Res
import io.github.johnnycube.pock8s.feature.portforward.generated.notifications_allow
import io.github.johnnycube.pock8s.feature.portforward.generated.notifications_off
import io.github.johnnycube.pock8s.feature.portforward.generated.notifications_settings
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_auto_port
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_connections_failed
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_copy
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_dismiss
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_empty
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_open
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_ports
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_running_for
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_stop
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_title
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_via
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.speech.spokenAge
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.stringResource

internal fun stopTag(id: String) = "tray-stop-$id"
internal fun dismissTag(id: String) = "tray-dismiss-$id"
internal const val NOTIFICATIONS_TAG = "tray-notifications"

/**
 * The activity tray. One card per forward: the cluster's code with its environment swatch, namespace and pod (and the
 * service it came through), the ports, the state with its glyph and word, and what can be done with it now.
 */
@Composable
fun ActivityScreen(
    state: ActivityScreenState,
    onIntent: (ActivityIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit = {},
    onOpen: (String) -> Unit = {},
    unopened: String? = null,
) {
    val horizontal = if (LocalLayoutClass.current == LayoutClass.COMPACT) 16.dp else 24.dp
    Column(modifier.fillMaxSize()) {
        Text(
            stringResource(Res.string.tray_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = horizontal, vertical = 12.dp).screenTitle(),
        )
        HorizontalDivider(color = Pock8sTheme.colors.line)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = horizontal, top = 12.dp, end = horizontal, bottom = listEndRoom(least = 12.dp)),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.showNotificationNotice) {
                item(key = "notifications") { NotificationNotice(state, onIntent) }
            }
            if (state.rows.isEmpty()) {
                item(key = "empty") {
                    Box(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                        Text(
                            stringResource(Res.string.tray_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Pock8sTheme.colors.textMuted,
                        )
                    }
                }
            }
            items(state.rows, key = { it.id }) { row -> ForwardCard(row, unopened, onIntent, onCopy, onOpen) }
        }
    }
}

@Composable
private fun NotificationNotice(state: ActivityScreenState, onIntent: (ActivityIntent) -> Unit) {
    Card(Modifier.widthIn(max = 720.dp).fillMaxWidth().testTag(NOTIFICATIONS_TAG)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.notifications_off), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { onIntent(ActivityIntent.AllowNotifications) }) {
                Text(stringResource(if (state.notificationsAskable) Res.string.notifications_allow else Res.string.notifications_settings))
            }
        }
    }
}

@Composable
private fun ForwardCard(
    row: ForwardRow,
    unopened: String?,
    onIntent: (ActivityIntent) -> Unit,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    val word = stateWord(row.state)
    OutlinedCard(Modifier.widthIn(max = 720.dp).fillMaxWidth(), border = BorderStroke(1.dp, Pock8sTheme.colors.line)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.environment?.let { EnvironmentSwatch(it) }
                row.clusterCode?.let { UntrustedText(it, style = MaterialTheme.typography.labelLarge) }
                UntrustedText(
                    "${row.namespace}/${row.pod}",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                )
            }
            row.via?.let {
                UntrustedText(
                    stringResource(Res.string.tray_via, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                )
            }
            val local = when (val state = row.state) {
                is PortForwardState.Active -> state.localPort.toString()
                is PortForwardState.Stopped -> state.localPort?.toString()
                else -> null
            } ?: if (row.requestedLocalPort == 0) stringResource(Res.string.tray_auto_port) else row.requestedLocalPort.toString()
            Text(
                stringResource(Res.string.tray_ports, row.podPort, row.url ?: "127.0.0.1:$local"),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusGlyph(row.state.health(), size = 14.dp)
                Text(word, style = MaterialTheme.typography.labelMedium)
            }
            if (row.running) {
                Text(
                    stringResource(Res.string.tray_running_for, formatAge(row.elapsed), formatAge(row.remaining)),
                    Modifier.spokenAs(stringResource(Res.string.tray_running_for, spokenAge(row.elapsed), spokenAge(row.remaining))),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                )
            }
            (row.state as? PortForwardState.Active)?.traffic?.let { traffic ->
                val last = traffic.lastFailure
                if (traffic.failed > 0 && last != null) {
                    Text(
                        stringResource(Res.string.tray_connections_failed, traffic.failed.toInt(), connectionFailureText(last)),
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
            }
            endText(row.state)?.let { WholeUntrustedText(it, style = MaterialTheme.typography.bodySmall) }
            if (row.url != null && row.url == unopened) Unopened()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                row.url?.let { url ->
                    OutlinedButton(onClick = { onCopy(url) }) { Text(stringResource(Res.string.tray_copy)) }
                    OutlinedButton(onClick = { onOpen(url) }) { Text(stringResource(Res.string.tray_open)) }
                }
                if (row.running) {
                    OutlinedButton(onClick = { onIntent(ActivityIntent.Stop(row.id)) }, modifier = Modifier.testTag(stopTag(row.id))) {
                        Text(stringResource(Res.string.tray_stop))
                    }
                } else {
                    TextAction(onClick = { onIntent(ActivityIntent.Dismiss(row.id)) }, modifier = Modifier.testTag(dismissTag(row.id))) {
                        Text(stringResource(Res.string.tray_dismiss))
                    }
                }
            }
        }
    }
}
