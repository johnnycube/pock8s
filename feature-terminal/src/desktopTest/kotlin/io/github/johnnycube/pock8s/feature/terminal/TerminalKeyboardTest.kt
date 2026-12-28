package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.guard.TYPED_CONFIRMATION_TAG
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Regression: a band of about the dock's height lay between the shell and the keyboard. */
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

    /** As measured on a phone held sideways (Gboard): 52 dp of status bar, a dock of 86, a keyboard of 254 over 411 in all. */
    private fun sideways(
        content: @Composable (WindowInsets) -> Unit,
        fontScale: Float = 1f,
        block: DesktopComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.renderWindow(923, 411, fontScale = fontScale, content = {
        Column(Modifier.fillMaxSize().padding(top = 52.dp)) {
            Box(Modifier.weight(1f)) { content(ime) }
            Box(Modifier.fillMaxWidth().height(86.dp))
        }
    }, block = block)

    private var covered by mutableStateOf(254)

    /** One object whose height changes, as the platform's is. */
    private val ime = object : WindowInsets {
        override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0

        override fun getTop(density: Density) = 0

        override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0

        override fun getBottom(density: Density) = with(density) { covered.dp.roundToPx() }
    }

    @Test
    fun outputStaysInViewAboveTheKeyboardOfAPhoneHeldSideways() = sideways({ keyboard ->
        TerminalScreen(TerminalFixtures.running(), TerminalFixtures.shell(100, 2), onIntent = {}, keyboard = keyboard)
    }) {
        val surface = onNodeWithTag(TERMINAL_SURFACE_TAG).getUnclippedBoundsInRoot()
        // A line is 13 sp by 1.3 high.
        assertTrue(surface.bottom - surface.top >= 34.dp, "two lines: the surface has ${surface.bottom - surface.top}")
        val keys = onNodeWithTag(keyTag("CTRL")).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(keys.bottom <= 160.dp && keys.bottom - keys.top >= 48.dp, "$keys")
        // Where the keys go stays readable, and the actions in reach.
        val identity = onNodeWithTag(IDENTITY_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(identity.top >= 52.dp && identity.bottom <= surface.top, "$identity")
        onNodeWithTag(ACTIONS_TAG).assertIsDisplayed().performClick()
        onNodeWithTag(COPY_TAG).assertExists()
        // The menu is a window of its own, before which some keyboards close: it stays open where its button goes.
        covered = 0
        waitForIdle()
        onNodeWithTag(COPY_TAG).assertExists()
    }

    /** The shell starts with the size measured under its confirmation, and a question or a notice during it resizes nothing. */
    @Test
    fun noCardChangesTheSizeOfTheShellOnAPhoneHeldSideways() = listOf(0, 254).forEach { height ->
        covered = height
        var state by mutableStateOf(TerminalFixtures.running())
        val sizes = mutableListOf<TerminalIntent.Resize>()
        sideways({ keyboard ->
            val onIntent = { intent: TerminalIntent -> if (intent is TerminalIntent.Resize) sizes += intent }
            TerminalScreen(state, TerminalFixtures.shell(100, 2), onIntent, keyboard = keyboard)
        }) {
            val measured = sizes.distinct()
            assertEquals(1, measured.size, "$measured")
            val question = TerminalFixtures.confirm().copy(identity = state.identity)
            listOf(
                question,
                TerminalFixtures.connecting(),
                TerminalFixtures.clipboard(),
                TerminalFixtures.paste(),
                TerminalFixtures.running(),
            )
                .forEach {
                    state = it
                    waitForIdle()
                    assertEquals(measured, sizes.distinct(), "keyboard $height, $it")
                }
        }
    }

    /** The key row keeps its place under a question and is out of reach there: not drawn, not found, not pressed. */
    @Test
    fun theKeysAreOutOfReachUnderAQuestionOnAPhoneHeldSideways() = listOf(0, 254).forEach { height ->
        covered = height
        val intents = mutableListOf<TerminalIntent>()
        var state by mutableStateOf(TerminalFixtures.running())
        sideways({ keyboard ->
            TerminalScreen(state, TerminalFixtures.shell(100, 2), onIntent = { intents += it }, keyboard = keyboard)
        }) {
            val esc = onNodeWithTag(keyTag("ESC")).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
            state = TerminalFixtures.paste()
            waitForIdle()
            onNodeWithTag(keyTag("ESC")).assertDoesNotExist()
            onAllNodesWithTag(ACTIONS_TAG).assertCountEquals(if (height > 0) 0 else 1)
            intents.clear()
            onRoot().performTouchInput { click(esc) }
            waitForIdle()
            assertEquals(emptyList(), intents)
        }
    }

    /** A notice is one line, so the keys stay in reach under it. */
    @Test
    fun theNoticeLeavesTheKeysOfAPhoneHeldSideways() = listOf(0 to 1f, 0 to 2f, 254 to 1f, 254 to 2f).forEach { (height, fontScale) ->
        covered = height
        sideways({ keyboard ->
            TerminalScreen(TerminalFixtures.clipboard(), TerminalFixtures.shell(100, 2), onIntent = {}, keyboard = keyboard)
        }, fontScale) {
            val keys = onNodeWithTag(keyTag("ESC")).assertIsDisplayed().getUnclippedBoundsInRoot()
            onNodeWithTag(ACTIONS_TAG).assertIsDisplayed()
            val dismiss = onNodeWithText("Dismiss").assertIsDisplayed().getBoundsInRoot()
            assertTrue(dismiss.bottom <= keys.top && dismiss.top >= 52.dp, "keyboard $height, font $fontScale: $dismiss above $keys")
        }
    }

    @Test
    fun theConfirmationStaysAboveTheKeyboardOfAPhoneHeldSideways() {
        covered = 0
        sideways({ keyboard ->
            TerminalScreen(TerminalFixtures.confirm(), TerminalFrame.blank(100, 5), onIntent = {}, keyboard = keyboard)
        }) {
            onNodeWithTag(TYPED_CONFIRMATION_TAG).performScrollTo().requestFocus()
            covered = 254
            waitForIdle()
            val field = onNodeWithTag(TYPED_CONFIRMATION_TAG).assertIsDisplayed().getBoundsInRoot()
            assertTrue(field.bottom <= 160.dp && field.bottom - field.top >= 48.dp, "$field")
            onNodeWithTag(TYPED_CONFIRMATION_TAG).performTextInput("app")
            val open = onNode(hasText("Open shell in ledger-0") and hasClickAction()).assertIsDisplayed().getBoundsInRoot()
            assertTrue(open.bottom <= 160.dp, "$open")

            // Without the keyboard the target comes first again: it is what is confirmed.
            covered = 0
            waitForIdle()
            onAllNodesWithText("prod-eu", substring = true).onFirst().assertIsDisplayed()
        }
    }

    /** A question that lies over the keys and the identity is a step like any other: a screen reader comes to its title. */
    @Test
    fun aQuestionIsReadFromItsTitleOnAPhoneHeldSideways() = listOf(0, 254).forEach { height ->
        covered = height
        val reader = TestReader()
        var state by mutableStateOf(TerminalFixtures.needsWindow())
        sideways({ keyboard ->
            reader.ProvideScreen {
                TerminalScreen(state, TerminalFixtures.shell(100, 2), onIntent = {}, keyboard = keyboard)
            }
        }) {
            reader.attach(this)
            state = TerminalFixtures.confirm()
            readerSettles()
            assertEquals("Open shell in ledger-0", reader.on, "keyboard $height")
        }
    }
}
