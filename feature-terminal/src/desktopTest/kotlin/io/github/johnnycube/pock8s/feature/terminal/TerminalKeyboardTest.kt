package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.guard.TYPED_CONFIRMATION_TAG
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertTrue

/** Emulator walk F11: a band of about the dock's height lay between the shell and the keyboard. */
@OptIn(ExperimentalTestApi::class)
class TerminalKeyboardTest {
    /** The screen above a dock of 92 dp, with a keyboard of [covered] dp over a phone of [height] dp. */
    private fun aboveTheDock(
        height: Int,
        covered: Int,
        content: @Composable (WindowInsets) -> Unit,
        block: DesktopComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), height = height, content = {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { content(WindowInsets(bottom = covered.dp)) }
            Box(Modifier.fillMaxWidth().height(92.dp))
        }
    }, block = block)

    @Test
    fun theKeyRowStandsOnTheKeyboard() = aboveTheDock(860, 320, { keyboard ->
        TerminalScreen(TerminalFixtures.running(), TerminalFixtures.shell(40, 20), onIntent = {}, keyboard = keyboard)
    }) {
        val bottom = onNodeWithTag(keyTag("CTRL")).getUnclippedBoundsInRoot().bottom
        assertTrue(bottom <= 540.dp && bottom > 500.dp, "the keys end at $bottom, the keyboard begins at 540")
    }

    @Test
    fun theConfirmationsButtonsStayAboveTheKeyboard() = listOf(860 to 320, 640 to 300).forEach { (height, covered) ->
        aboveTheDock(height, covered, { keyboard ->
            TerminalScreen(TerminalFixtures.confirm(), TerminalFixtures.shell(40, 20), onIntent = {}, keyboard = keyboard)
        }) {
            onNodeWithTag(TYPED_CONFIRMATION_TAG).requestFocus()
            waitForIdle()
            val bottom = onNodeWithText("Cancel").assertIsDisplayed().getUnclippedBoundsInRoot().bottom
            assertTrue(bottom <= (height - covered).dp, "$height: Cancel ends at $bottom")
        }
    }
}
