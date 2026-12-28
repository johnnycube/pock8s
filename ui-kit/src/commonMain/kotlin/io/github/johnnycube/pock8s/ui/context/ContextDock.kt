package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.johnnycube.pock8s.ui.chips.CommandButton
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.environment.EnvironmentBand
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.clearOfEdges
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.context_activity
import io.github.johnnycube.pock8s.ui.resources.context_command
import io.github.johnnycube.pock8s.ui.resources.context_home
import io.github.johnnycube.pock8s.ui.text.LARGE_FONT_SCALE
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The context dock of compact and medium windows (spec, "Context dock"): Home, cluster, kind, namespace, activity and
 * the command button, at the bottom where the thumb is, with the environment band along its top edge. Kind comes before
 * namespace so the dock reads like the `:` command and k9s (`:deploy shop`). It keeps this place and shape on every
 * screen, so each switch is two taps from anywhere.
 *
 * [demoSaid]: something else on the screen already says in words that this is the demo cluster. The word Demo then gives way here
 * when the dock would not stay on one line.
 */
@Composable
fun ContextDock(state: ContextBarState, actions: ContextBarActions, modifier: Modifier = Modifier, demoSaid: Boolean = false) {
    // Large text has its own way: the word goes under the code, and kind and namespace get their second line.
    val markYields = demoSaid && state.cluster?.demo == true && LocalDensity.current.fontScale < LARGE_FONT_SCALE
    val colors = Pock8sTheme.colors
    Surface(color = colors.raised, contentColor = colors.text, modifier = modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
        Column(Modifier.clearOfEdges(WindowInsetsSides.Bottom)) {
            val cluster = state.cluster
            if (cluster != null) {
                EnvironmentBand(cluster.environment, Modifier.fillMaxWidth().height(Dimensions.EnvironmentBand))
            } else {
                Box(Modifier.fillMaxWidth().height(Dimensions.EnvironmentBand))
            }
            DockLayout(
                start = {
                    IconAction(
                        Pock8sIcons.Home,
                        stringResource(Res.string.context_home),
                        actions.onHome,
                        Modifier.testTag(ContextTags.HOME),
                    )
                    ClusterChip(cluster, state, actions, Modifier.testTag(ContextTags.CLUSTER), markYields = markYields)
                },
                kind = { if (cluster != null) KindChip(state, actions, Modifier.testTag(ContextTags.KIND)) },
                namespace = {
                    if (cluster != null) NamespaceChip(state, actions, Modifier.testTag(ContextTags.NAMESPACE), compact = true)
                },
                end = {
                    if (state.activityCount > 0) ActivityButton(state.activityCount, actions.onActivity)
                    CommandButton(stringResource(Res.string.context_command), actions.onCommand, Modifier.testTag(ContextTags.COMMAND))
                },
                startYields = markYields,
                modifier = Modifier.fillMaxWidth().clearOfEdges(WindowInsetsSides.Horizontal).padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
internal fun ActivityButton(count: Int, onClick: () -> Unit) {
    BadgedBox(badge = {
        Badge(containerColor = Pock8sTheme.colors.text, contentColor = Pock8sTheme.colors.canvas) { Text(count.toString()) }
    }) {
        IconAction(Pock8sIcons.Activity, pluralStringResource(Res.plurals.context_activity, count, count), onClick)
    }
}

/**
 * The dock's places. On one line the namespace takes what the others leave and shrinks first, with a middle ellipsis, down to
 * [NamespaceWanted]; the command button stays at the end, where the thumb expects it. At the normal text size more gives way
 * before the namespace gets shorter than that: first what the start can do without ([startYields], down to its least width), then
 * the kind, at its end, then the gaps. Only then the namespace shrinks on, to [NamespaceLeast]. When not even that is left (large
 * text on a narrow phone, a long chip of the cluster), kind and namespace get a line of their own under the others: which
 * namespace an action runs in is never left out.
 */
@Composable
private fun DockLayout(
    start: @Composable () -> Unit,
    kind: @Composable () -> Unit,
    namespace: @Composable () -> Unit,
    end: @Composable () -> Unit,
    startYields: Boolean,
    modifier: Modifier = Modifier,
) {
    val spacing = Arrangement.spacedBy(Gap)
    Layout(
        contents = listOf(
            { Row(horizontalArrangement = spacing, verticalAlignment = Alignment.CenterVertically) { start() } },
            kind,
            namespace,
            { Row(horizontalArrangement = spacing, verticalAlignment = Alignment.CenterVertically) { end() } },
        ),
        modifier = modifier,
    ) { (startPart, kindPart, namespacePart, endPart), constraints ->
        val width = constraints.maxWidth
        val wide = Gap.roundToPx()
        val dock = Dimensions.DockHeight.roundToPx()
        val endPlaced = endPart.first().measure(Constraints(maxWidth = width))
        val kindWidth = kindPart.firstOrNull()?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
        val namespaceWhole = namespacePart.firstOrNull()?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
        val namespaceWanted = minOf(namespaceWhole, NamespaceWanted.roundToPx() + ChipPadding.roundToPx())
        val namespaceLeast = minOf(namespaceWhole, NamespaceLeast.roundToPx() + ChipPadding.roundToPx())
        // At the normal text size the kind and the gaps give way, so that a phone's dock keeps its one line.
        val normal = fontScale < LARGE_FONT_SCALE
        val kindLeast = if (normal) minOf(kindWidth, Dimensions.MinTouchTarget.roundToPx()) else kindWidth
        val tight = if (normal) TightGap.roundToPx() else wide
        val start = startPart.first()
        val startLeast = if (startYields) start.minIntrinsicWidth(Constraints.Infinity) else 0

        // What is left for the three gaps.
        fun gaps(start: Int, kind: Int, namespace: Int) = width - start - kind - namespace - endPlaced.width
        // Only where that saves the line: on two lines the start has room for all it has.
        val shortStart = startYields && gaps(start.maxIntrinsicWidth(Constraints.Infinity), kindWidth, namespaceWanted) < 3 * wide &&
            gaps(startLeast, kindLeast, namespaceLeast) >= 3 * tight
        val startRoom = if (shortStart) startLeast else (width - endPlaced.width - wide).coerceAtLeast(0)
        val startPlaced = start.measure(Constraints(maxWidth = startRoom))
        val oneLine = gaps(startPlaced.width, kindLeast, namespaceLeast) / 3 >= tight
        val gap = if (oneLine) (gaps(startPlaced.width, kindLeast, namespaceWanted) / 3).coerceIn(tight, wide) else wide
        val between = width - startPlaced.width - endPlaced.width - 2 * gap
        val room = if (oneLine) between else width
        val kindRoom = (room - gap - namespaceWanted).coerceAtLeast(if (oneLine) kindLeast else 0)
        val kindPlaced = kindPart.firstOrNull()?.measure(Constraints(maxWidth = kindRoom))
        val rest = room - gap - (kindPlaced?.width ?: 0)
        val namespacePlaced = namespacePart.firstOrNull()?.measure(Constraints(maxWidth = rest.coerceAtLeast(0)))
        val chips = maxOf(kindPlaced?.height ?: 0, namespacePlaced?.height ?: 0)
        val first = maxOf(dock, startPlaced.height, endPlaced.height, if (oneLine) chips else 0)
        layout(width, if (oneLine) first else first + chips + SecondLineBottom.roundToPx()) {
            fun centred(height: Int, line: Int) = (line - height) / 2
            val x = if (oneLine) startPlaced.width + gap else 0
            val y = if (oneLine) 0 else first
            val line = if (oneLine) first else chips
            startPlaced.placeRelative(0, centred(startPlaced.height, first))
            kindPlaced?.placeRelative(x, y + centred(kindPlaced.height, line))
            namespacePlaced?.placeRelative(x + (kindPlaced?.width ?: 0) + gap, y + centred(namespacePlaced.height, line))
            endPlaced.placeRelative(width - endPlaced.width, centred(endPlaced.height, first))
        }
    }
}

private val Gap = 2.dp

/** The least [Gap] between the parts that keeps one line: the chips' outlines still stand apart. */
private val TightGap = 0.5.dp

/** Four characters of the namespace and the ellipsis between them, scaled with the text: all else gives way before this. */
private val NamespaceWanted = 54.sp

/** What the namespace keeps at least on one line: three characters and the ellipsis. */
private val NamespaceLeast = 40.sp

/** What a [ContextChip] adds to its text. */
private val ChipPadding = 20.dp

/** Under the second line, as the first line's chips keep from the dock's edge. */
private val SecondLineBottom = 6.dp
