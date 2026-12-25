package io.github.johnnycube.pock8s.ui.keys

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The start of a pane or a sheet: it takes the keys without being a stop on the way of the Tab key. */
@OptIn(ExperimentalTestApi::class)
class QuietFocusTest {
    private val start = QuietFocus()
    private val keys = mutableListOf<Key>()
    private lateinit var modes: InputModeManager

    private fun ComposeUiTest.show() {
        setContent {
            modes = LocalInputModeManager.current
            Column(
                Modifier.onKeyEvent {
                    keys += it.key
                    false
                },
            ) {
                Box(Modifier.quietFocus(start))
                Box(Modifier.testTag("first").size(48.dp).focusable())
                Box(Modifier.testTag("second").size(48.dp).focusable())
            }
        }
    }

    private fun ComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    @Test
    fun keysArriveAndTheNextTabGoesToTheFirstControl() = runComposeUiTest {
        show()
        runOnIdle { assertTrue(start.request()) }
        runOnIdle { assertTrue(start.active) }
        press(Key.J)
        assertTrue(Key.J in keys)
        press(Key.Tab)
        onNodeWithTag("first").assertIsFocused()
        assertFalse(start.active)
    }

    @Test
    fun theTabKeyNeverStopsOnIt() = runComposeUiTest {
        show()
        runOnIdle { start.request() }
        val stops = List(5) {
            press(Key.Tab)
            start.active
        }
        assertEquals(List(5) { false }, stops)
        onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { repeat(3) { pressKey(Key.Tab) } } }
        runOnIdle { assertFalse(start.active) }
    }

    @Test
    fun itTakesTheFocusInTouchModeToo() = runComposeUiTest {
        show()
        runOnIdle { modes.requestInputMode(InputMode.Touch) }
        runOnIdle { assertTrue(start.request()) }
        runOnIdle { assertTrue(start.active) }
    }

    @Test
    fun aRequestForAControlThatIsNotThereChangesNothing() = runComposeUiTest {
        show()
        runOnIdle { start.request() }
        runOnIdle { assertFalse(FocusRequester().requestFocusIfThere()) }
        runOnIdle { assertTrue(start.active) }
    }
}
