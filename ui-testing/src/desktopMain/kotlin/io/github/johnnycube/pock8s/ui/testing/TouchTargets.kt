package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import io.github.johnnycube.pock8s.ui.layout.CompactByChoice
import kotlin.math.roundToInt
import kotlin.test.assertEquals

/**
 * Everything that can be pressed or toggled takes a finger on at least 48 by 48 dp, and a screen reader's frame around it is as
 * large.
 *
 * The area is worked out as Compose does it for Android's accessibility tree: a control that is drawn smaller reaches out to 48 dp,
 * and what is drawn over it or stands after it takes its own part away. So a low row under a button takes the button's lower half,
 * which its size alone does not say.
 *
 * A control the edge of a list or of the window cuts is not measured in that direction, and the rows and keys that the user has at
 * their compact size ([CompactByChoice]) not at all; nor is a control of 1 dp, which only a keyboard and a screen reader find.
 *
 * [ScreenshotMatrix] asks this of every screen it draws, so a new control is checked with its first screenshot.
 */
@OptIn(ExperimentalTestApi::class)
fun DesktopComposeUiTest.assertTouchTargets() {
    val least = density.density * LEAST
    val faults = onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
        reach(root).filter { (node, _) ->
            node.canBePressed && CompactByChoice !in node.config && node.size.width > density.density
        }.mapNotNull { (node, area) ->
            val tag = node.tag()
            val low = area.height < least - 1 && !node.cutIn { it.height to size.height }
            val narrow = area.width < least - 1 && !node.cutIn { it.width to size.width }
            val dp = { px: Float -> (px / density.density).roundToInt() }
            "$tag \"${node.name()}\" has ${dp(area.width)} by ${dp(area.height)} dp".takeIf { low || narrow }
        }
    }
    assertEquals(emptyList(), faults.distinct())
}

private const val LEAST = 48

private fun SemanticsNode.tag(): String =
    generateSequence(this) { it.parent }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) } ?: "a control"

private fun SemanticsNode.name(): String = (
    config.getOrNull(SemanticsProperties.ContentDescription) ?: config.getOrNull(SemanticsProperties.Text)?.map { it.text }
        ?: children.map { it.name() }
    ).joinToString(" ").take(40)

private fun SemanticsNode.cutIn(of: SemanticsNode.(Rect) -> Pair<Float, Int>): Boolean = of(boundsInRoot).let { (shown, whole) ->
    shown <
        whole - 1
}

/** Each node under [root] with what is left of its reach, front to back: `getAllUncoveredSemanticsNodesToIntObjectMap` of Compose. */
private fun reach(root: SemanticsNode): List<Pair<SemanticsNode, Rect>> {
    // What no control in front has taken yet, in parts that do not overlap.
    var free = listOf(root.boundsInRoot)
    val found = mutableListOf<Pair<SemanticsNode, Rect>>()
    fun visit(node: SemanticsNode) {
        // A lazy list keeps a row that was scrolled away for the next one, where it stood last.
        if (!node.layoutInfo.isPlaced) return
        val touched = node.touchBoundsInRoot
        val left = free.map { it.intersect(touched) }.filter { it.width > 0 && it.height > 0 }
        if (left.isEmpty()) return
        found += node to Rect(left.minOf { it.left }, left.minOf { it.top }, left.maxOf { it.right }, left.maxOf { it.bottom })
        // What is under a sheet has no semantics of its own any more, but its nodes are still found.
        if (!node.config.isClearingSemantics) node.children.asReversed().forEach(::visit)
        if (node.isRead) free = free.flatMap { it.without(touched) }
    }
    visit(root)
    return found
}

/** What is left of this without [taken]: the parts above, below, left and right of it. */
private fun Rect.without(taken: Rect): List<Rect> {
    val cut = intersect(taken)
    if (cut.width <= 0 || cut.height <= 0) return listOf(this)
    return listOf(
        Rect(left, top, right, cut.top),
        Rect(left, cut.bottom, right, bottom),
        Rect(left, cut.top, cut.left, cut.bottom),
        Rect(cut.right, cut.top, right, cut.bottom),
    ).filter { it.width > 0 && it.height > 0 }
}

/** Whether a screen reader has something to say or to do here; a box around others takes no part away from them. */
private val SemanticsNode.isRead: Boolean
    get() = config.isMergingSemanticsOfDescendants || canBePressed || SemanticsProperties.Text in config ||
        SemanticsProperties.ContentDescription in config || SemanticsProperties.StateDescription in config
