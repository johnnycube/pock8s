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
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The context dock of compact and medium windows (spec, "Context dock"): Home, cluster, kind, namespace, activity and
 * the command button, at the bottom where the thumb is, with the environment band along its top edge. Kind comes before
 * namespace so the dock reads like the `:` command and k9s (`:deploy shop`). It keeps this place and shape on every
 * screen, so each switch is two taps from anywhere.
 */
@Composable
fun ContextDock(state: ContextBarState, actions: ContextBarActions, modifier: Modifier = Modifier) {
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
                    ClusterChip(cluster, state, actions, Modifier.testTag(ContextTags.CLUSTER))
                },
                kind = { if (cluster != null) KindChip(state, actions, Modifier.testTag(ContextTags.KIND)) },
                namespace = {
                    if (cluster != null) NamespaceChip(state, actions, Modifier.testTag(ContextTags.NAMESPACE), compact = true)
                },
                end = {
                    if (state.activityCount > 0) ActivityButton(state.activityCount, actions.onActivity)
                    CommandButton(stringResource(Res.string.context_command), actions.onCommand, Modifier.testTag(ContextTags.COMMAND))
                },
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
 * The dock's places. On one line the namespace takes what the others leave and shrinks first, with a middle ellipsis; the
 * command button stays at the end, where the thumb expects it. When that would leave the namespace less than a few
 * characters (large text on a narrow phone, a long kind), kind and namespace get a line of their own under the others:
 * which namespace an action runs in is never left out.
 */
@Composable
private fun DockLayout(
    start: @Composable () -> Unit,
    kind: @Composable () -> Unit,
    namespace: @Composable () -> Unit,
    end: @Composable () -> Unit,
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
        val gap = Gap.roundToPx()
        val dock = Dimensions.DockHeight.roundToPx()
        val endPlaced = endPart.first().measure(Constraints(maxWidth = width))
        val startPlaced = startPart.first().measure(Constraints(maxWidth = (width - endPlaced.width - gap).coerceAtLeast(0)))
        val kindWidth = kindPart.firstOrNull()?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
        val shortest = NamespaceText.roundToPx() + ChipPadding.roundToPx()
        val namespaceWidth = minOf(namespacePart.firstOrNull()?.maxIntrinsicWidth(Constraints.Infinity) ?: 0, shortest)
        val left = startPlaced.width + gap
        val between = width - left - endPlaced.width - gap
        val oneLine = kindWidth + gap + namespaceWidth <= between
        val room = if (oneLine) between else width
        val kindPlaced = kindPart.firstOrNull()?.measure(Constraints(maxWidth = (room - gap - namespaceWidth).coerceAtLeast(0)))
        val rest = room - gap - (kindPlaced?.width ?: 0)
        val namespacePlaced = namespacePart.firstOrNull()?.measure(Constraints(maxWidth = rest.coerceAtLeast(0)))
        val chips = maxOf(kindPlaced?.height ?: 0, namespacePlaced?.height ?: 0)
        val first = maxOf(dock, startPlaced.height, endPlaced.height, if (oneLine) chips else 0)
        layout(width, if (oneLine) first else first + chips + SecondLineBottom.roundToPx()) {
            fun centred(height: Int, line: Int) = (line - height) / 2
            val x = if (oneLine) left else 0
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

/** About five characters of the namespace, scaled with the text. */
private val NamespaceText = 42.sp

/** What a [ContextChip] adds to its text. */
private val ChipPadding = 20.dp

/** Under the second line, as the first line's chips keep from the dock's edge. */
private val SecondLineBottom = 6.dp
