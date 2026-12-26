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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.keys.LocalScreenReader
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.readerSettles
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
    fun tabGoesRoundInTheSheet() = runDesktopComposeUiTest {
        setContent { Screen(open = true) }
        waitForIdle()
        val stops = List(6) {
            press(Key.Tab)
            focusedControl()
        }
        assertEquals(listOf("Close", "cancel", "confirm", "Close", "cancel", "confirm"), stops)
        val back = List(3) {
            onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
            waitForIdle()
            focusedControl()
        }
        assertEquals(listOf("cancel", "Close", "confirm"), back)
    }

    @Test
    fun anArrowStopsAtTheEdgeOfTheSheet() = runDesktopComposeUiTest {
        setContent { Screen(open = true) }
        waitForIdle()
        onNodeWithTag("confirm").requestFocus()
        repeat(2) {
            press(Key.DirectionDown)
            onNodeWithTag("confirm").assertIsFocused()
        }
    }

    /** The one control with the focus, by its tag or its name. */
    private fun ComposeUiTest.focusedControl(): String? = onAllNodes(isFocused()).fetchSemanticsNodes().single().config.run {
        getOrNull(SemanticsProperties.TestTag) ?: getOrNull(SemanticsProperties.ContentDescription)?.single()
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

    /** A screen reader does not know where the keyboard starts in a sheet; it gets the title, in touch mode too. */
    @Test
    fun aScreenReaderIsBroughtToTheTitle() = runDesktopComposeUiTest {
        var own by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalScreenReader provides true) {
                Pock8sTheme(ThemeVariant.DARK) {
                    key(own) {
                        Overlay("Delete", OverlayPlacement.DIALOG, onDismiss = {}, showTitle = !own) {
                            if (own) Text("Remove it?", Modifier.sheetTitle())
                            TextAction(onClick = {}, modifier = Modifier.testTag("in")) { Text("Next") }
                        }
                    }
                }
            }
        }
        for ((ownTitle, title) in listOf(false to "Delete", true to "Remove it?")) {
            own = ownTitle
            settle()
            onNode(hasText(title) and isHeading()).assertIsFocused()
            repeat(4) {
                press(Key.Tab)
                onNode(hasText(title) and isHeading()).assertIsNotFocused()
            }
        }
    }

    /** TalkBack drops a focus that comes while the control it is on goes; so it is brought to the title by itself, each time. */
    @Test
    fun theReaderComesToTheTitleEachTimeASheetOpens() = runDesktopComposeUiTest {
        val reader = TestReader().also { it.attach(this) }
        var open by mutableStateOf(false)
        setContent { reader.Provide { Screen(open) } }
        repeat(3) {
            reader.goTo("behind-1")
            open = true
            readerSettles()
            assertEquals("Delete", reader.on, "time ${it + 1}")
            open = false
            readerSettles()
        }
    }

    @Test
    fun aScreenReaderLeavesAFieldThatTookTheFocusAlone() = runDesktopComposeUiTest {
        setContent { CompositionLocalProvider(LocalScreenReader provides true) { Screen(open = true, field = true) } }
        settle()
        onNodeWithTag("field").assertIsFocused()
    }

    /** The reader's own place, which Compose's focus says nothing of: a double tap opens a sheet without any focus. */
    private fun reader(there: () -> Set<String>, block: ComposeUiTest.(sheets: (List<String>) -> Unit, went: List<String>) -> Unit) =
        runDesktopComposeUiTest {
            val went = mutableListOf<String>()
            var sheets by mutableStateOf(emptyList<String>())
            val place = ReaderPlace().apply {
                mark = {
                    if ("First" in sheets && sheets.size > 1) {
                        "in-First"
                    } else if (sheets.lastOrNull() == "First") {
                        "opener"
                    } else {
                        null
                    }
                }
                bring = { mark -> (mark in there()).also { if (it) went += mark as String } }
            }
            setContent {
                val scope = rememberCoroutineScope()
                val after = remember { FocusAfterOverlay(scope, place, toTitle = { went += "title" }, toShell = {}) }
                CompositionLocalProvider(LocalFocusAfterOverlay provides after) {
                    Pock8sTheme(ThemeVariant.DARK) {
                        for (title in sheets) key(title) { Overlay(title, OverlayPlacement.DIALOG, onDismiss = {}) { Text("Text") } }
                    }
                }
            }
            block({ open ->
                sheets = open
                waitForIdle()
            }, went)
        }

    @Test
    fun theReaderIsBackWhereItWasAfterASheet() = reader({ setOf("opener") }) { show, went ->
        show(listOf("First"))
        assertEquals(emptyList(), went)
        show(emptyList())
        assertEquals(listOf("opener"), went)
    }

    @Test
    fun theReaderIsBackOnItsRowAfterASheetThatFollowedAnother() {
        for (between in listOf(listOf("Second"), listOf("First", "Second"))) {
            reader({ setOf("opener") }) { show, went ->
                show(listOf("First"))
                show(between)
                show(listOf("Second"))
                assertEquals(emptyList(), went)
                show(emptyList())
                assertEquals(listOf("opener"), went, "$between")
            }
        }
    }

    @Test
    fun theReaderGoesToTheTitleWhenItsControlIsGone() = reader({ emptySet() }) { show, went ->
        show(listOf("First"))
        show(emptyList())
        assertEquals(listOf("title"), went)
    }

    private fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }
}
