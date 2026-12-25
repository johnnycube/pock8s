package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import io.github.johnnycube.pock8s.ui.testing.LargeRows
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import kotlin.test.Test

/** Every state of the terminal at compact, medium and expanded width in light and dark, and with large text. */
class TerminalScreenshotTest {
    private fun capture(name: String, state: TerminalScreenState, frame: (Int, Int) -> TerminalFrame = TerminalFixtures::shell) =
        ScreenshotMatrix.capture(name) { variant ->
            val (columns, rows) = TerminalFixtures.size(variant)
            TerminalScreen(state, frame(columns, rows), onIntent = {})
        }

    @Test
    fun running() = capture("terminal-running", TerminalFixtures.running())

    @Test
    fun secondKeyPageWithCtrlLatched() = capture("terminal-keys-second-page", TerminalFixtures.running(page = 1, ctrl = true))

    @Test
    fun vi() = capture("terminal-vi", TerminalFixtures.running(), TerminalFixtures::vi)

    @Test
    fun confirmOnProduction() = capture("terminal-confirm", TerminalFixtures.confirm(), { c, r -> TerminalFrame.blank(c, r) })

    @Test
    fun needsWindow() = capture("terminal-needs-window", TerminalFixtures.needsWindow(), { c, r -> TerminalFrame.blank(c, r) })

    @Test
    fun connecting() = capture("terminal-connecting", TerminalFixtures.connecting(), { c, r -> TerminalFrame.blank(c, r) })

    @Test
    fun exited() = capture("terminal-exited", TerminalFixtures.exited())

    @Test
    fun failed() = capture("terminal-failed", TerminalFixtures.failed(), { c, r -> TerminalFrame.blank(c, r) })

    @Test
    fun locked() = capture("terminal-locked", TerminalFixtures.locked())

    @Test
    fun paste() = capture("terminal-paste", TerminalFixtures.paste())

    @Test
    fun longPaste() = capture("terminal-paste-long", TerminalFixtures.longPaste())

    @Test
    fun clipboardRefused() = capture("terminal-clipboard-refused", TerminalFixtures.clipboard())

    /** The app's setting for large keys: they wrap instead of scrolling. */
    @Test
    fun largeKeys() = ScreenshotMatrix.capture("terminal-large-keys") { variant ->
        val (columns, rows) = TerminalFixtures.size(variant)
        LargeRows { TerminalScreen(TerminalFixtures.running(), TerminalFixtures.shell(columns, rows), onIntent = {}) }
    }

    /** The ring inside the edge while the keys of a keyboard go to the program. */
    @Test
    fun focused() = ScreenshotMatrix.capture(
        "terminal-focused",
        sizes = listOf(ScreenshotSize.COMPACT),
        interact = { onNodeWithTag(TERMINAL_INPUT_TAG).requestFocus() },
    ) { variant ->
        val (columns, rows) = TerminalFixtures.size(variant)
        TerminalScreen(TerminalFixtures.running(), TerminalFixtures.shell(columns, rows), onIntent = {})
    }

    @Test
    fun colours() = capture("terminal-colours", TerminalFixtures.running(), TerminalFixtures::colours)

    @Test
    fun coloursOnTrueBlack() = ScreenshotMatrix.capture(
        "terminal-colours-true-black",
        sizes = listOf(ScreenshotSize.COMPACT),
        themes = listOf(ScreenshotTheme.TRUE_BLACK),
    ) { variant ->
        val (columns, rows) = TerminalFixtures.size(variant)
        TerminalScreen(TerminalFixtures.running(), TerminalFixtures.colours(columns, rows), onIntent = {})
    }

    /** Large text: the strip wraps, the key row keeps its touch size and scrolls, the cells grow with the font scale. */
    @Test
    fun runningLargeFont() = ScreenshotMatrix.captureLargeFont("terminal-running", height = 860) {
        // At twice the font size a 320 dp phone holds about 20 columns.
        TerminalScreen(TerminalFixtures.running(), TerminalFixtures.shell(19, 20), onIntent = {})
    }

    @Test
    fun exitedLargeFont() = ScreenshotMatrix.captureLargeFont("terminal-exited", height = 860) {
        TerminalScreen(TerminalFixtures.exited(), TerminalFixtures.shell(19, 20), onIntent = {})
    }
}
