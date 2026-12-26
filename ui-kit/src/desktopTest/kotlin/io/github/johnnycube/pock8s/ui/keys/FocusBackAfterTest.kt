package io.github.johnnycube.pock8s.ui.keys

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertNotEquals

/** A button that is disabled while its request runs loses the focus by that, and has it again when the request failed. */
@OptIn(ExperimentalTestApi::class)
class FocusBackAfterTest {
    private var working by mutableStateOf(false)

    private fun ComposeUiTest.buttons() {
        setContent {
            Column {
                Button(onClick = {}, modifier = Modifier.testTag("first")) { Text("Details") }
                Button(onClick = {}, enabled = !working, modifier = Modifier.testTag("send").focusBackAfter(working)) { Text("Unlock") }
            }
        }
        // A key first: without a keyboard nothing holds the focus.
        onRoot().performKeyInput { pressKey(Key.Tab) }
    }

    private fun ComposeUiTest.request() {
        working = true
        waitForIdle()
        assertNotEquals(true, onNodeWithTag("send").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused))
        working = false
        waitForIdle()
    }

    @Test
    fun theFocusIsBackOnTheButtonAfterItsRequest() = runComposeUiTest {
        buttons()
        onNodeWithTag("send").requestFocus()
        request()
        onNodeWithTag("send").assertIsFocused()
        // And once more: a second try that fails as well.
        request()
        onNodeWithTag("send").assertIsFocused()
    }

    @Test
    fun aFocusThatWasElsewhereStaysThere() = runComposeUiTest {
        buttons()
        onNodeWithTag("first").requestFocus()
        request()
        onNodeWithTag("first").assertIsFocused()
    }
}
