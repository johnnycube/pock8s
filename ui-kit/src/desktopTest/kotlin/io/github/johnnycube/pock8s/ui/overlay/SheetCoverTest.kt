@file:OptIn(ExperimentalTestApi::class)

package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.keys.requestFocusIfThere
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What is around an open sheet is out of reach for a screen reader and the keyboard; what is in it is not. */
class SheetCoverTest {
    private var sheets by mutableStateOf(emptySet<String>())
    private var waits by mutableStateOf(false)
    private var dismissed = 0
    private val beside = FocusRequester()
    private var contentSteppedBack: () -> Boolean = { false }

    @Composable
    private fun Control(tag: String, modifier: Modifier = Modifier) =
        TextAction(onClick = {}, modifier = modifier.testTag(tag)) { Text(tag) }

    @Composable
    private fun Sheet(name: String) {
        if (name in sheets) {
            Overlay("Sheet $name", OverlayPlacement.DIALOG, onDismiss = { dismissed++ }) { Control("in-$name") }
        }
    }

    /** Two panes, a dock and a sheet of the window; the first pane's screen has its content in a region of its own. */
    @Composable
    private fun Window() = Pock8sTheme(ThemeVariant.DARK) {
        ProvideSheetCover {
            Box(Modifier.fillMaxSize()) {
                Column {
                    SheetRegion {
                        SheetRegion {
                            Control("content")
                            contentSteppedBack = rememberSteppedBack()
                        }
                        Sheet("first")
                        Sheet("second")
                    }
                    SheetRegion {
                        SheetRegion { Control("beside", Modifier.focusRequester(beside)) }
                        if (waits) Control("cancel")
                        StaysInReach(waits)
                    }
                    Box(Modifier.outOfReachUnderSheets()) { Control("dock") }
                }
                Sheet("window")
            }
        }
    }

    private fun ComposeUiTest.inReach(): Set<String> {
        waitForIdle()
        fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
        // Not the unmerged tree: a test sees there what is cleared, a screen reader does not.
        return onRoot().fetchSemanticsNode().all().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet()
    }

    private val behind = setOf("content", "beside", "dock")

    @Test
    fun aSheetCoversEveryRegionButItsOwn() = runDesktopComposeUiTest {
        setContent { Window() }
        assertEquals(behind, inReach())
        assertFalse(contentSteppedBack())
        for (sheet in listOf("first", "window")) {
            sheets = setOf(sheet)
            assertEquals(setOf("in-$sheet"), inReach())
            assertTrue(contentSteppedBack(), "what is in it can tell")
        }
        sheets = emptySet()
        assertEquals(behind, inReach())
        assertFalse(contentSteppedBack())
    }

    @Test
    fun onlyTheSheetOpenedLastIsInReach() = runDesktopComposeUiTest {
        setContent { Window() }
        sheets = setOf("first")
        waitForIdle()
        sheets = setOf("first", "second")
        assertEquals(setOf("in-second"), inReach())
        sheets = setOf("first")
        assertEquals(setOf("in-first"), inReach())
        sheets = setOf("first", "window")
        assertEquals(setOf("in-window"), inReach())
    }

    /** A delete that counts down in one pane can be cancelled while a sheet is open in the other. */
    @Test
    fun whatStaysInReachLeavesOnlyTheContentOfItsPaneCovered() = runDesktopComposeUiTest {
        setContent { Window() }
        waits = true
        sheets = setOf("first")
        assertEquals(setOf("in-first", "cancel"), inReach())
        waits = false
        assertEquals(setOf("in-first"), inReach())
    }

    @Test
    fun aCoveredRegionTakesNoFocus() = runDesktopComposeUiTest {
        setContent { Window() }
        sheets = setOf("first")
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertFalse(runOnIdle { beside.requestFocusIfThere() })
        sheets = emptySet()
        waitForIdle()
        assertTrue(runOnIdle { beside.requestFocusIfThere() })
        onNodeWithTag("beside").assertIsFocused()
    }

    @Test
    fun theScrimHasNoActionAndNoNameAndATapOnItCloses() = runDesktopComposeUiTest(width = 600, height = 600) {
        setContent { Window() }
        sheets = setOf("window")
        waitForIdle()
        fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
        val whole = onRoot().fetchSemanticsNode()
        val unnamed = whole.all().filter { SemanticsActions.OnClick in it.config && it.size == whole.size }
        assertEquals(emptyList(), unnamed.map { it.config.toString() })
        onRoot().performTouchInput { click(Offset(5f, height - 5f)) }
        waitForIdle()
        assertEquals(1, dismissed)
    }
}
