package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.chips.shapedIndication
import io.github.johnnycube.pock8s.ui.environment.EnvironmentBand
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.context_breadcrumb
import io.github.johnnycube.pock8s.ui.resources.context_command_field
import io.github.johnnycube.pock8s.ui.resources.context_command_hint
import io.github.johnnycube.pock8s.ui.resources.context_command_shortcut
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * The context breadcrumb on top of expanded windows: cluster › namespace › kind › drill levels, then the command
 * field. The first three open their pickers as popovers, a drill level pops back to it. Same state as the dock, so
 * resizing a window keeps every value in view. What does not fit on one line, at a large font size, goes to the next.
 */
@Composable
fun ContextBreadcrumb(state: ContextBarState, actions: ContextBarActions, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    val title = stringResource(Res.string.context_breadcrumb)
    Surface(
        color = colors.raised,
        contentColor = colors.text,
        modifier = modifier.fillMaxWidth().semantics {
            isTraversalGroup = true
            paneTitle = title
        },
    ) {
        Column {
            val cluster = state.cluster
            if (cluster != null) EnvironmentBand(cluster.environment, Modifier.fillMaxWidth().height(Dimensions.EnvironmentBand))
            Row(
                Modifier.fillMaxWidth().heightIn(min = Dimensions.BreadcrumbHeight).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(Modifier.weight(1f), itemVerticalAlignment = Alignment.CenterVertically) {
                    ClusterChip(cluster, state, actions, Modifier.testTag(ContextTags.CLUSTER), showName = true)
                    if (cluster != null) {
                        Separator()
                        NamespaceChip(state, actions, Modifier.widthIn(max = 280.dp.scaledLikeText()).testTag(ContextTags.NAMESPACE))
                        Separator()
                        KindChip(state, actions, Modifier.testTag(ContextTags.KIND), showPlural = true)
                        state.crumbs.forEachIndexed { index, crumb ->
                            Separator()
                            CrumbSegment(crumb, last = index == state.crumbs.lastIndex) { actions.onCrumb(index + 1) }
                        }
                    }
                }
                if (state.activityCount > 0) ActivityButton(state.activityCount, actions.onActivity)
                CommandField(actions.onCommand)
            }
        }
    }
}

@Composable
private fun Separator() {
    Icon(
        Pock8sIcons.ChevronRight,
        contentDescription = null,
        tint = Pock8sTheme.colors.textMuted,
        modifier = Modifier.size(16.dp.scaledLikeText()),
    )
}

@Composable
private fun CrumbSegment(crumb: Crumb, last: Boolean, onClick: () -> Unit) {
    val colors = Pock8sTheme.colors
    Box(
        Modifier
            .heightIn(min = Dimensions.MinTouchTarget)
            .widthIn(max = 260.dp.scaledLikeText())
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = !last, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        UntrustedText(crumb.label, style = Pock8sTheme.type.mono, color = if (last) colors.text else colors.textMuted)
    }
}

/** Looks like a search field, opens the palette as a centred dialog. Shows the shortcut, so keyboard users learn it. */
@Composable
private fun CommandField(onClick: () -> Unit) {
    val colors = Pock8sTheme.colors
    val hint = stringResource(Res.string.context_command_hint)
    val shortcut = stringResource(Res.string.context_command_shortcut)
    val description = stringResource(Res.string.context_command_field, hint, shortcut)
    Surface(
        shape = FieldShape,
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outline),
        contentColor = colors.textMuted,
        modifier = Modifier
            .padding(start = 8.dp)
            .heightIn(min = Dimensions.MinTouchTarget)
            .widthIn(min = 220.dp)
            .clip(FieldShape)
            .focusReturnsHere()
            .clickable(interactionSource = null, indication = shapedIndication(FieldShape), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .testTag(ContextTags.COMMAND),
    ) {
        Row(
            // The field's description says it all; the drawn texts would only repeat it.
            Modifier.clearAndSetSemantics {}.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(":", style = Pock8sTheme.type.code, color = colors.text)
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Surface(shape = RoundedCornerShape(4.dp), border = BorderStroke(1.dp, colors.line), color = colors.raised) {
                Text(
                    shortcut,
                    style = Pock8sTheme.type.monoSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
    }
}

private val FieldShape = RoundedCornerShape(10.dp)
