// NOT COMPILED YET. The layout follows the spec, section "Context dock".
package io.github.johnnycube.pock8s.ui.dock

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Everything the dock shows. The dock keeps this place and shape on every screen. */
@Immutable
data class DockState(
    /** Two to four characters, for example `PRD`. */
    val clusterCode: String,
    /** Colour of the cluster's environment. Shown on the chip border and the top edge only. */
    val environmentColor: Color,
    /** True while the cluster is read-only. Shows the lock. */
    val readOnly: Boolean,
    /** Seconds left in the write window, or 0. Shown as a countdown in the cluster chip. */
    val writeWindowSeconds: Long,
    /** Null for cluster scoped kinds. `all` is passed in as text by the caller. */
    val namespace: String?,
    /** Short name of the kind, for example `po`, `deploy`, `hr`. */
    val kind: String,
    /** Running logs, terminals and port-forwards. The badge is hidden at 0. */
    val activityCount: Int,
)

/** A tap opens the picker. A long press jumps to the previous value. */
@Immutable
data class DockActions(
    val onHome: () -> Unit,
    val onCluster: () -> Unit,
    val onPreviousCluster: () -> Unit,
    val onNamespace: () -> Unit,
    val onPreviousNamespace: () -> Unit,
    val onKind: () -> Unit,
    val onPreviousKind: () -> Unit,
    val onActivity: () -> Unit,
    val onCommand: () -> Unit,
)

private val DockHeight = 56.dp
private val ChipHeight = 36.dp
private val MinTouchTarget = 48.dp

@Composable
fun ContextDock(state: DockState, actions: DockActions, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 3.dp) {
        Column {
            // The environment edge tells production from lab at a glance on every screen.
            Box(Modifier.fillMaxWidth().height(3.dp).background(state.environmentColor))
            Row(
                modifier = Modifier.fillMaxWidth().height(DockHeight).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DockButton(label = "⌂", description = "Home", onClick = actions.onHome)
                DockChip(
                    text = clusterLabel(state),
                    description = "Cluster ${state.clusterCode}" + if (state.readOnly) ", read-only" else "",
                    borderColor = state.environmentColor,
                    bold = true,
                    onClick = actions.onCluster,
                    onLongClick = actions.onPreviousCluster,
                )
                DockChip(
                    text = state.namespace ?: "-",
                    description = "Namespace ${state.namespace ?: "none, cluster scoped"}",
                    modifier = Modifier.weight(1f),
                    onClick = actions.onNamespace,
                    onLongClick = actions.onPreviousNamespace,
                )
                DockChip(
                    text = state.kind,
                    description = "Kind ${state.kind}",
                    monospace = true,
                    onClick = actions.onKind,
                    onLongClick = actions.onPreviousKind,
                )
                if (state.activityCount > 0) {
                    DockButton(
                        label = state.activityCount.toString(),
                        description = "${state.activityCount} running sessions",
                        onClick = actions.onActivity,
                    )
                }
                DockButton(label = ":", description = "Command palette", emphasized = true, onClick = actions.onCommand)
            }
        }
    }
}

private fun clusterLabel(state: DockState): String = when {
    state.writeWindowSeconds > 0 -> "${state.clusterCode} ${state.writeWindowSeconds / 60}:${(state.writeWindowSeconds % 60).toString().padStart(2, '0')}"
    state.readOnly -> "${state.clusterCode} 🔒"
    else -> state.clusterCode
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.DockChip(
    text: String,
    description: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    bold: Boolean = false,
    monospace: Boolean = false,
) {
    Box(
        modifier = modifier
            .height(MinTouchTarget)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onClickLabel = "choose",
                onLongClickLabel = "switch to previous",
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(percent = 50),
            border = BorderStroke(1.5.dp, borderColor),
            color = Color.Transparent,
            modifier = Modifier.height(ChipHeight).widthIn(min = 56.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                Text(
                    text = text,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DockButton(label: String, description: String, onClick: () -> Unit, emphasized: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(MinTouchTarget)
            .combinedClickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = if (emphasized) colors.primaryContainer else Color.Transparent,
            border = if (emphasized) BorderStroke(2.dp, colors.primary) else null,
            modifier = Modifier.size(if (emphasized) 44.dp else 36.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = label,
                    fontWeight = FontWeight.SemiBold,
                    style = if (emphasized) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}
