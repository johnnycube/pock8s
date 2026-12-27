package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.guard.TYPED_CONFIRMATION_TAG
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

    /** The lines and blocks the terminal draws itself, as its font has none of them. */
    @Test
    fun drawings() = ScreenshotMatrix.capture("terminal-drawings", sizes = listOf(ScreenshotSize.COMPACT)) { variant ->
        val (columns, rows) = TerminalFixtures.size(variant)
        TerminalScreen(TerminalFixtures.running(), TerminalFixtures.drawings(columns, rows), onIntent = {})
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

    /** On a phone held sideways, and above its keyboard, drawn as a plain box: who and where in one line, output, the keys. */
    @Test
    fun runningSideways() = listOf("sideways" to 0, "sideways-keyboard" to 254).forEach { (file, covered) ->
        ScreenshotMatrix.captureWindow("terminal-running", file, 923, 411) {
            Sideways(covered) {
                TerminalScreen(
                    TerminalFixtures.running(),
                    TerminalFixtures.shell(
                        110,
                        if (covered >
                            0
                        ) {
                            2
                        } else {
                            9
                        },
                    ),
                    {},
                    keyboard = it,
                )
            }
        }
    }

    @Test
    fun confirmSideways() = listOf("sideways" to 0, "sideways-keyboard" to 254).forEach { (file, covered) ->
        ScreenshotMatrix.captureWindow(
            "terminal-confirm",
            file,
            923,
            411,
            interact = { if (covered > 0) onNodeWithTag(TYPED_CONFIRMATION_TAG).performScrollTo().requestFocus() },
        ) {
            Sideways(covered) { TerminalScreen(TerminalFixtures.confirm(), TerminalFrame.blank(110, 5), {}, keyboard = it) }
        }
    }

    @Composable
    private fun Sideways(covered: Int, content: @Composable (WindowInsets) -> Unit) {
        Column(Modifier.fillMaxSize().padding(top = 52.dp)) {
            Box(Modifier.weight(1f)) { content(WindowInsets(bottom = covered.dp)) }
            Box(Modifier.fillMaxWidth().height(86.dp))
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().height(covered.dp).background(Color.Gray))
        }
    }
}
