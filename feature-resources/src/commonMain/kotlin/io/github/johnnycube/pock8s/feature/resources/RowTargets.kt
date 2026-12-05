package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.onSecondaryClick
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

/** Width of the trailing info zone: 48dp, the touch target floor (research "Row interaction", exact sizes). */
internal val InfoZoneWidth: Dp = 48.dp

/**
 * The two targets of a list row: the body drills (or opens the detail on leaf kinds), the trailing info zone opens the
 * detail, long press and right click open the action sheet. The zone and its divider exist only when the kind drills,
 * so the divider always means "two targets".
 *
 * Screen readers get one stop per row: the body's click with [drillLabel], and custom actions for details and the
 * sheet. The zone clears its own semantics, so it is not a second stop.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RowTargets(
    drills: Boolean,
    selected: Boolean,
    height: Dp,
    drillLabel: String,
    detailsLabel: String,
    actionsLabel: String,
    onBody: () -> Unit,
    onInfo: () -> Unit,
    onActions: () -> Unit,
    modifier: Modifier = Modifier,
    body: @Composable RowScope.() -> Unit,
) {
    val currentActions by rememberUpdatedState(onActions)
    val currentInfo by rememberUpdatedState(onInfo)
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Row(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(background)
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(detailsLabel) { currentInfo(); true },
                    CustomAccessibilityAction(actionsLabel) { currentActions(); true },
                )
            }
            // The whole row is the body's target; the info zone below sits on top and takes its own taps first.
            .combinedClickable(
                onClickLabel = if (drills) drillLabel else detailsLabel,
                onLongClickLabel = actionsLabel,
                onLongClick = onActions,
                onClick = if (drills) onBody else onInfo,
            )
            .onSecondaryClick { currentActions() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically, content = body)
        if (drills) {
            val outline = Pock8sTheme.colors.line
            Box(Modifier.width(1.dp).height(32.dp).background(outline))
            Box(
                Modifier
                    .size(InfoZoneWidth, height)
                    .clearAndSetSemantics { }
                    .clickable(onClick = onInfo),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Pock8sIcons.Info, contentDescription = null, tint = Pock8sTheme.colors.textMuted, modifier = Modifier.size(24.dp))
            }
        }
    }
}
