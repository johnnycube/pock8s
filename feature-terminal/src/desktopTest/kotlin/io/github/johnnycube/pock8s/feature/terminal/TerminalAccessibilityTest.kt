package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace
import io.github.johnnycube.pock8s.ui.layout.LocalLargeRows
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.ProvideSheetCover
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.assertOnlyTheSheetIsInReach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The terminal for a screen reader and a switch: a way to the keyboard, the lines one by one, and what is announced. */
@OptIn(ExperimentalTestApi::class)
class TerminalAccessibilityTest {
    private var state by mutableStateOf(TerminalFixtures.running())
    private var frame by mutableStateOf(TerminalFixtures.shell(COLUMNS, ROWS))
    private val reader = ReaderPlace()

    private fun terminal(block: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            CompositionLocalProvider(LocalReaderPlace provides reader) { TerminalScreen(state, frame, onIntent = {}) }
        }, block = block)

    private fun output(text: String) = TerminalFixtures.frameOf(COLUMNS, ROWS, text)

    /** The nodes of the lines: row and text, from the top. */
    private fun DesktopComposeUiTest.rows(): Map<String, String> =
        onAllNodes(SemanticsMatcher("a line") { it.tag().startsWith("terminal-row:") }).fetchSemanticsNodes().associate { node ->
            node.tag() to node.config[SemanticsProperties.Text].single().text
        }

    private fun androidx.compose.ui.semantics.SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag).orEmpty()

    @Test
    fun theSurfaceOpensTheKeyboardByItsClickAction() = terminal {
        val surface = onNodeWithTag(TERMINAL_SURFACE_TAG)
        assertEquals("Show the keyboard", surface.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        surface.performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithTag(TERMINAL_INPUT_TAG).assertIsFocused()
        state = TerminalFixtures.exited()
        waitForIdle()
        assertNull(surface.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick), "no shell, nothing to type into")
    }

    @Test
    fun theMenuShowsTheKeyboard() = terminal {
        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(KEYBOARD_TAG).performClick()
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        onNodeWithTag(TERMINAL_INPUT_TAG).assertIsFocused()
        state = TerminalFixtures.exited()
        waitForIdle()
        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(KEYBOARD_TAG).assertDoesNotExist()
    }

    @Test
    fun eachLineWithTextIsANodeAndABlankOneIsNot() {
        frame = output("$ ls\r\n\r\nNAME      READY\r\n$ ")
        terminal {
            assertEquals(
                mapOf(terminalRowTag(0) to "$ ls", terminalRowTag(2) to "NAME READY", terminalRowTag(3) to "$"),
                rows(),
            )
            assertNull(onNodeWithTag(TERMINAL_SURFACE_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text))
            fun says(
                row: Int,
            ) = onNodeWithTag(terminalRowTag(row)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
            assertEquals("Cursor", says(3))
            assertNull(says(0))
        }
    }

    /** Each line stands where the canvas draws it, so a finger that looks for it finds it. */
    @Test
    fun theLinesLieOverTheirRows() = terminal {
        val top = onNodeWithTag(TERMINAL_SURFACE_TAG).fetchSemanticsNode().boundsInRoot.top
        val first = onNodeWithTag(terminalRowTag(0)).fetchSemanticsNode().boundsInRoot
        val fifth = onNodeWithTag(terminalRowTag(5)).fetchSemanticsNode().boundsInRoot
        assertEquals(top, first.top)
        assertEquals(top + 5 * first.height, fifth.top, 5f)
    }

    @Test
    fun aLineBeingReadKeepsItsText() {
        frame = output("one\r\ntwo\r\nthree\r\nfour")
        terminal {
            runOnIdle { reader.at(terminalRowTag(3)) }
            waitForIdle()
            frame = output("two\r\nthree\r\nfour\r\nfive")
            mainClock.advanceTimeBy(1_000)
            assertEquals("four", rows()[terminalRowTag(3)])
            runOnIdle { reader.left() }
            mainClock.advanceTimeBy(1_000)
            assertEquals("five", rows()[terminalRowTag(3)])
        }
    }

    /** The reader stays on a row while it scrolls the surface: it hears the lines that came into view. */
    @Test
    fun aLineBeingReadFollowsTheUsersScrolling() {
        val engine = TerminalEngine(COLUMNS, 5, kotlinx.coroutines.Dispatchers.Unconfined)
        fun run(block: suspend TerminalEngine.() -> Unit) = kotlinx.coroutines.runBlocking { engine.block() }.let { engine.frame.value }
        frame = run { feed((1..20).joinToString("\r\n") { "line $it" }.encodeToByteArray()) }
        terminal {
            runOnIdle { reader.at(terminalRowTag(1)) }
            waitForIdle()
            assertEquals("line 17", rows()[terminalRowTag(1)])
            frame = run { scrollBy(4) }
            waitForIdle()
            assertEquals("line 13", rows()[terminalRowTag(1)])
        }
    }

    /** What is announced from now on, by a clock that the test moves in steps shorter than an announcement lasts. */
    private fun DesktopComposeUiTest.heard(millis: Long, each: (Long) -> Unit = {}): List<String> {
        val heard = mutableListOf<String>()
        var last = emptySet<Int>()
        for (step in 0 until millis / STEP) {
            each(step)
            mainClock.advanceTimeBy(STEP)
            val nodes = onAllNodesWithTag(ANNOUNCEMENT_TAG).fetchSemanticsNodes()
            nodes.filter { it.id !in last }.forEach { heard += it.config[SemanticsProperties.ContentDescription].single() }
            last = nodes.map { it.id }.toSet()
        }
        return heard
    }

    @Test
    fun outputThatRestedIsAnnouncedOnce() {
        frame = output("$ ")
        terminal {
            mainClock.autoAdvance = false
            assertEquals(emptyList(), heard(1_500), "the prompt of a new shell")
            frame = output("$ \r\nhello\r\n$ ")
            assertEquals(emptyList(), heard(500))
            assertEquals(listOf("Output: hello, $"), heard(6_000))
            onNodeWithTag(ANNOUNCEMENT_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun aLongOutputSaysItsCount() {
        frame = output("$ ")
        terminal {
            mainClock.autoAdvance = false
            heard(1_500)
            frame = output("$ \r\n" + (1..12).joinToString("\r\n"))
            assertEquals(listOf("Output, 12 lines. The last 4: 9, 10, 11, 12"), heard(3_000))
        }
    }

    @Test
    fun aFloodSaysThatOutputIsStillComing() {
        frame = output("$ ")
        terminal {
            mainClock.autoAdvance = false
            heard(1_500)
            assertEquals(listOf("Output is still coming."), heard(12_000) { step -> frame = output("$ \r\n$step") })
        }
    }

    @Test
    fun aFullScreenProgramIsAnnouncedAndItsScreenIsNot() {
        frame = output("$ ")
        terminal {
            mainClock.autoAdvance = false
            heard(1_500)
            frame = TerminalFixtures.vi(COLUMNS, ROWS)
            assertEquals(listOf("Full-screen program. Read the screen line by line."), heard(4_000))
            frame = output("$ vi\r\n$ ")
            assertEquals(listOf("Back at the shell."), heard(4_000))
        }
    }

    /** The palette, for one, over a terminal whose shell goes on: what it prints meanwhile is not said, also not afterwards. */
    @Test
    fun nothingIsAnnouncedWhileASheetCoversTheTerminal() {
        var open by mutableStateOf(false)
        frame = output("$ ")
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            ProvideSheetCover {
                SheetRegion { TerminalScreen(state, frame, onIntent = {}) }
                if (open) Overlay("Command palette", OverlayPlacement.BOTTOM_SHEET, onDismiss = { open = false }) { Text("Rows") }
            }
        }) {
            mainClock.autoAdvance = false
            heard(1_500)
            open = true
            heard(500)
            frame = output("$ \r\nhello\r\n$ ")
            assertEquals(emptyList(), heard(6_000))
            assertOnlyTheSheetIsInReach()
            open = false
            assertEquals(emptyList(), heard(2_000))
            frame = output("$ \r\nhello\r\n$ \r\nagain\r\n$ ")
            assertEquals(listOf("Output: again, $"), heard(6_000))
        }
    }

    private fun DesktopComposeUiTest.keys(): Map<String, DpRect> {
        val keys = onAllNodes(SemanticsMatcher("a key") { it.tag().startsWith(keyTag("")) && it.tag() != KEY_ROW_TAG })
        return keys.fetchSemanticsNodes().mapIndexed { index, node -> node.tag() to keys[index].getUnclippedBoundsInRoot() }.toMap()
    }

    @Test
    fun everyKeyIsFortyEightHigh() = terminal {
        assertEquals(9, keys().size)
        for ((key, bounds) in keys()) assertTrue(bounds.height >= 48.dp, "$key: ${bounds.height}")
    }

    /** On as many lines as they need, on both pages, on a phone of 360 dp. */
    @Test
    fun withLargeKeysEveryKeyIsFortyEightWideAndNoneIsScrolledAway() {
        for (page in 0..1) {
            ScreenshotMatrix.renderWindow(360, 800, content = {
                CompositionLocalProvider(LocalLargeRows provides true) {
                    TerminalScreen(TerminalFixtures.running(page = page), frame, onIntent = {})
                }
            }) {
                assertTrue(keys().size > 8)
                for ((key, bounds) in keys()) {
                    assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp, "$key: $bounds")
                    assertTrue(bounds.left >= 0.dp && bounds.right <= 360.dp && bounds.bottom <= 800.dp, "$key: $bounds")
                }
            }
        }
    }

    private companion object {
        const val COLUMNS = 44
        const val ROWS = 20
        const val STEP = 100L
    }
}
