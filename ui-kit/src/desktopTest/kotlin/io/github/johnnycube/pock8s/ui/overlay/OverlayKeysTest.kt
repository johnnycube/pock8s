@file:OptIn(ExperimentalTestApi::class)

package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sheet over a screen holds the keyboard while it is open, and Esc closes it. */
class OverlayKeysTest {
    private var dismissed = 0
    private var behind by mutableIntStateOf(3)

    @Composable
    private fun Screen(open: Boolean, field: Boolean = false) = Pock8sTheme(ThemeVariant.DARK) {
        val root = remember { FocusRequester() }
        CompositionLocalProvider(LocalFocusAfterOverlay provides remember { FocusAfterOverlay { root.requestFocus() } }) {
            Box(Modifier.fillMaxSize().focusRequester(root).testTag("root").focusable()) { Content(open, field) }
        }
    }

    @Composable
    private fun Content(open: Boolean, field: Boolean) {
        Box {
            Column {
                repeat(3) { if (it < behind) TextAction(onClick = {}, modifier = Modifier.testTag("behind-$it")) { Text("Behind $it") } }
            }
            if (open) {
                Overlay("Delete", OverlayPlacement.DIALOG, onDismiss = { dismissed++ }) {
                    if (field) {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        OutlinedTextField("", onValueChange = {}, modifier = Modifier.focusRequester(focus).testTag("field"))
                    }
                    TextButton(onClick = {}, modifier = Modifier.testTag("cancel")) { Text("Cancel") }
                    TextButton(onClick = {}, modifier = Modifier.testTag("confirm")) { Text("Confirm") }
                }
            }
        }
    }

    private fun ComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    @Test
    fun escClosesTheSheetBeforeAnythingInItWasTouched() = runDesktopComposeUiTest {
        setContent { Screen(open = true) }
        waitForIdle()
        press(Key.Escape)
        assertEquals(1, dismissed)
    }

    @Test
    fun tabStaysInTheSheet() = runDesktopComposeUiTest {
        setContent { Screen(open = true) }
        waitForIdle()
        repeat(8) {
            press(Key.Tab)
            repeat(3) { index -> onNodeWithTag("behind-$index").assertIsNotFocused() }
        }
    }

    @Test
    fun aFieldThatTakesTheFocusKeepsIt() = runDesktopComposeUiTest {
        setContent { Screen(open = true, field = true) }
        waitForIdle()
        onNodeWithTag("field").assertIsFocused()
        press(Key.Escape)
        assertEquals(1, dismissed)
    }

    @Test
    fun theFocusGoesBackToTheControlThatOpenedTheSheet() = runDesktopComposeUiTest {
        var open by mutableStateOf(false)
        setContent { Screen(open) }
        onNodeWithTag("behind-1").requestFocus()
        waitForIdle()
        open = true
        waitForIdle()
        onNodeWithTag("behind-1").assertIsNotFocused()
        open = false
        waitForIdle()
        onNodeWithTag("behind-1").assertIsFocused()
    }

    /** A row's actions, then the confirmation of one: the first sheet's control is gone when the second one closes. */
    @Test
    fun theFocusGoesBackAfterASheetThatFollowedAnother() = runDesktopComposeUiTest {
        var sheets by mutableStateOf(emptyList<String>())
        setContent { Sheets(sheets) }
        for (between in listOf(listOf("Second"), listOf("First", "Second"), emptyList())) {
            onNodeWithTag("opener").requestFocus()
            sheets = listOf("First")
            waitForIdle()
            onNodeWithTag("in-First").requestFocus()
            sheets = between
            waitForIdle()
            sheets = listOf("Second")
            waitForIdle()
            onNodeWithTag("opener").assertIsNotFocused()
            sheets = emptyList()
            waitForIdle()
            onNodeWithTag("opener").assertIsFocused()
        }
    }

    @Composable
    private fun Sheets(open: List<String>) = Pock8sTheme(ThemeVariant.DARK) {
        val root = remember { FocusRequester() }
        CompositionLocalProvider(LocalFocusAfterOverlay provides remember { FocusAfterOverlay { root.requestFocus() } }) {
            Box(Modifier.fillMaxSize().focusRequester(root).testTag("root").focusable()) {
                TextAction(onClick = {}, modifier = Modifier.testTag("opener")) { Text("Open") }
                for (title in open) {
                    key(title) {
                        Overlay(title, OverlayPlacement.DIALOG, onDismiss = {}) {
                            TextAction(onClick = {}, modifier = Modifier.testTag("in-$title")) { Text("Next") }
                        }
                    }
                }
            }
        }
    }

    /** The control is gone (its row went with an update): the shell gets the keyboard, so its keys and Esc work. */
    @Test
    fun theFocusGoesToTheShellWhenTheControlIsGone() = runDesktopComposeUiTest {
        var open by mutableStateOf(false)
        setContent { Screen(open) }
        onNodeWithTag("behind-1").requestFocus()
        open = true
        waitForIdle()
        behind = 1
        waitForIdle()
        open = false
        waitForIdle()
        onNodeWithTag("root").assertIsFocused()
    }

    /** Opened by a key of the shell: no control had the focus, and none gets it. */
    @Test
    fun theFocusGoesBackToTheShellThatHadIt() = runDesktopComposeUiTest {
        var open by mutableStateOf(false)
        setContent { Screen(open) }
        onNodeWithTag("behind-1").requestFocus()
        onNodeWithTag("root").requestFocus()
        open = true
        waitForIdle()
        open = false
        waitForIdle()
        onNodeWithTag("root").assertIsFocused()
    }
}
