package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.johnnycube.pock8s.ui.chips.CommandButton
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.shapedIndication
import io.github.johnnycube.pock8s.ui.environment.EnvironmentBand
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.clearOfEdges
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.context_clusters
import io.github.johnnycube.pock8s.ui.resources.context_command
import io.github.johnnycube.pock8s.ui.resources.context_home
import io.github.johnnycube.pock8s.ui.resources.context_pinned_kinds
import io.github.johnnycube.pock8s.ui.resources.context_settings
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * The left rail of expanded windows (spec, "Adaptive layout"): every cluster as a tile with its environment edge, then
 * the pinned and recent kinds of the active cluster. A tile switches in one interaction; the breadcrumb chips keep the
 * full pickers. The rail stays mounted while a desktop window is resized across the breakpoint's neighbourhood, so it
 * does not jump.
 */
@Composable
fun ContextRail(state: ContextBarState, rail: RailState, actions: ContextBarActions, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Surface(color = colors.raised, contentColor = colors.text, modifier = modifier.fillMaxHeight().width(Dimensions.RailWidth)) {
        Column(
            // Its ground reaches the edges; the clock and the gesture bar are not over its buttons.
            Modifier
                .fillMaxSize()
                .clearOfEdges(WindowInsetsSides.Vertical)
                .semantics { isTraversalGroup = true }
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconAction(Pock8sIcons.Home, stringResource(Res.string.context_home), actions.onHome, Modifier.testTag(ContextTags.HOME))
            CommandButton(stringResource(Res.string.context_command), actions.onCommand, Modifier.testTag(ContextTags.COMMAND))
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RailHeading(stringResource(Res.string.context_clusters))
                rail.clusters.forEach { cluster ->
                    // Keyed, so a tile and its focus belong to the cluster, not to a place another cluster moves into.
                    key(cluster.id) {
                        RailCluster(cluster, active = cluster.id == state.cluster?.id) { actions.onCluster(cluster.id) }
                    }
                }
                if (rail.kinds.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = colors.line)
                    RailHeading(stringResource(Res.string.context_pinned_kinds))
                    rail.kinds.forEach { kind ->
                        key(kind.kind) {
                            RailKind(kind, active = kind.kind == state.kind?.kind) { actions.onKind(kind.kind) }
                        }
                    }
                }
            }
            if (state.activityCount > 0) ActivityButton(state.activityCount, actions.onActivity)
            IconAction(Pock8sIcons.Settings, stringResource(Res.string.context_settings), actions.onSettings)
        }
    }
}

@Composable
private fun RailHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = Pock8sTheme.colors.textMuted,
        maxLines = 1,
        softWrap = false,
        autoSize = railAutoSize(MaterialTheme.typography.labelSmall),
        // Its room is that of the tiles: at twice the font size "Clusters" reached from edge to edge of the rail.
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 2.dp).semantics { heading() },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RailCluster(cluster: ClusterBadge, active: Boolean, onClick: () -> Unit) {
    val colors = Pock8sTheme.colors
    val description = clusterDescription(cluster)
    RailTile(active, description, onClick, Modifier.testTag(ContextTags.railCluster(cluster.code))) {
        val side = if (largeFont()) 2.dp else 6.dp
        Box(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(start = Dimensions.EnvironmentBand + side, end = side, top = 6.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // A flow, so the lock goes under a code it does not fit beside.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val code = Pock8sTheme.type.code
                    Text(cluster.code, style = code, maxLines = 1, softWrap = false, autoSize = railAutoSize(code))
                    if (cluster.readOnly && cluster.writeWindowLeft == null) {
                        Icon(
                            Pock8sIcons.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp.scaledLikeText()),
                            tint = colors.textMuted,
                        )
                    }
                }
                // Extra width shows more information, never bigger elements: the name under the code.
                val name = MaterialTheme.typography.labelSmall
                UntrustedText(
                    cluster.name,
                    // The lines come closer together as the text gets smaller.
                    style = if (largeFont()) name.copy(textAlign = TextAlign.Center, lineHeight = 1.3.em) else name,
                    color = colors.textMuted,
                    maxLength = 24,
                    // A name of one word gets smaller instead of breaking inside the word.
                    maxLines = if (largeFont() && cluster.name.any { !it.isLetterOrDigit() }) 2 else 1,
                    autoSize = railAutoSize(name),
                )
                if (cluster.demo) DemoMark(Modifier.padding(top = 2.dp), autoSize = railAutoSize(name))
            }
            // As high as the text beside it, which gives the tile its height.
            Box(Modifier.matchParentSize()) {
                EnvironmentBand(cluster.environment, Modifier.width(Dimensions.EnvironmentBand).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun RailKind(kind: KindBadge, active: Boolean, onClick: () -> Unit) {
    RailTile(
        active,
        kindDescription(kind),
        onClick,
        Modifier.testTag(ContextTags.railKind(kind.shortName)),
        height = Dimensions.MinTouchTarget,
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            val code = Pock8sTheme.type.code
            UntrustedText(kind.shortName, style = code, maxLength = KIND_NAME_LIMIT, autoSize = railAutoSize(code))
        }
    }
}

/**
 * The rail keeps its width: at a large font size a text its lines do not hold gets smaller, and only then is cut. Null at the
 * sizes below, where the text is drawn at its own. As poctos's rail.
 */
@Composable
@ReadOnlyComposable
private fun railAutoSize(style: TextStyle): TextAutoSize? =
    if (largeFont()) TextAutoSize.StepBased(minFontSize = SmallestText, maxFontSize = style.fontSize) else null

private val SmallestText = 7.sp

/** A tile of at least [height], higher where its text is. */
@Composable
private fun RailTile(
    active: Boolean,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 56.dp,
    content: @Composable () -> Unit,
) {
    val colors = Pock8sTheme.colors
    Surface(
        shape = TileShape,
        color = if (active) colors.selected else Color.Transparent,
        border = if (active) BorderStroke(2.dp, colors.accent) else BorderStroke(1.dp, colors.outline),
        contentColor = colors.text,
        modifier = modifier
            .width(Dimensions.RailWidth - 16.dp)
            .heightIn(min = height)
            .clip(TileShape)
            .focusReturnsHere()
            .clickable(interactionSource = null, indication = shapedIndication(TileShape), role = Role.Tab, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                selected = active
            },
    ) {
        content()
    }
}

private val TileShape = RoundedCornerShape(10.dp)
