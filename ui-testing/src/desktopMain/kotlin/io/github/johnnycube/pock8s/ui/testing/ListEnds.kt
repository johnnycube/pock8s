package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.ListEndRoom
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where the last row of a list scrolled to its end ends, and where the list does, in the window. */
data class ListEnd(val row: Dp, val list: Dp)

/** Scrolls [list] to its end. It fails for a list that has nothing to scroll, whose end would say nothing. */
@OptIn(ExperimentalTestApi::class)
fun DesktopComposeUiTest.endOf(list: SemanticsMatcher): ListEnd {
    fun left() = onNode(list).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].run { maxValue() - value() }
    assertTrue(left() > 0f, "all rows are in view")
    // Step by step: one scroll past rows of different heights may stop short of the end.
    repeat(MOST_STEPS) {
        if (left() <= 0f) return@repeat
        onNode(list).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, STEP) }
        waitForIdle()
    }
    assertTrue(left() <= 0f, "the end is not reached")
    val node = onNode(list).fetchSemanticsNode()
    return with(node.layoutInfo.density) {
        ListEnd(node.children.maxOf { it.positionInRoot.y + it.size.height }.toDp(), (node.positionInRoot.y + node.size.height).toDp())
    }
}

/**
 * The last row of [list] can be scrolled clear of a tablet's floating taskbar: an expanded window has [ListEndRoom] below it, in
 * place of the list's own [margin] and not on top of it. A medium window and a phone have no such bar and keep the margin.
 * [inside] is the space that the last row itself has below what it shows, in every window.
 */
@OptIn(ExperimentalTestApi::class)
fun assertRoomForTheTaskbar(list: SemanticsMatcher, margin: Dp = 0.dp, inside: Dp = 0.dp, content: @Composable () -> Unit) {
    val rooms = listOf(LayoutClass.COMPACT to 400, LayoutClass.MEDIUM to 700, LayoutClass.EXPANDED to 1280).associate { (layout, width) ->
        var shown: LayoutClass? = null
        var room = 0.dp
        ScreenshotMatrix.renderWindow(width, height = 500, content = {
            shown = LocalLayoutClass.current
            content()
        }) { room = endOf(list).let { it.list - it.row } }
        assertEquals(layout, shown)
        layout to room
    }
    assertEquals(ListEndRoom + inside, rooms.getValue(LayoutClass.EXPANDED), "below the last row of an expanded window")
    for (layout in listOf(LayoutClass.COMPACT, LayoutClass.MEDIUM)) {
        assertEquals(margin + inside, rooms.getValue(layout), "a $layout window keeps the list's own margin")
    }
}

/** Runs [check] for every case, and only then fails, with each case that failed under its [name]. */
fun <T> forEveryCase(vararg cases: T, name: (T) -> String = { "$it" }, check: (T) -> Unit) {
    val failed = cases.mapNotNull { case ->
        try {
            check(case)
            null
        } catch (failure: AssertionError) {
            AssertionError("${name(case)}: ${failure.message}", failure)
        }
    }
    if (failed.isEmpty()) return
    throw AssertionError(failed.joinToString("\n") { it.message.orEmpty() }).apply { failed.forEach(::addSuppressed) }
}

private const val STEP = 300f
private const val MOST_STEPS = 200
