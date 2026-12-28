package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
import io.github.johnnycube.pock8s.ui.action.LEFT_WRITES_TAG
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.layout.LocalScreenEdges
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.TextRoom
import io.github.johnnycube.pock8s.ui.testing.standsOnOneLine
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A phone held sideways has its camera at the left or the right edge: screens, bars, dock and pickers stay clear of it. */
@OptIn(ExperimentalTestApi::class)
class ShellEdgesTest {
    private fun sideways(state: ShellState, writes: List<LeftWrites> = emptyList(), block: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.renderWindow(915, 412, content = {
            CompositionLocalProvider(LocalScreenEdges provides ShellSamples.SIDEWAYS_EDGES) {
                ShellScreen(state, onIntent = {}, writes = writes) { Box(Modifier.fillMaxSize().testTag("screen")) }
            }
        }, block = block)

    @Test
    fun `the screen, the bars and the dock stand beside the camera`() = sideways(ShellSamples.listShown, ShellSamples.leftWrites) {
        val screen = onNodeWithTag("screen").getUnclippedBoundsInRoot()
        assertEquals(44.dp, screen.left)
        assertEquals(24.dp, screen.top)
        assertEquals(915.dp, screen.right)
        assertTrue(onNodeWithTag(LEFT_WRITES_TAG).getUnclippedBoundsInRoot().left >= 44.dp)
        val home = onNodeWithTag(ContextTags.HOME).getUnclippedBoundsInRoot()
        assertTrue(home.left >= 44.dp, "${home.left}")
        assertTrue(home.bottom <= 392.dp, "above the gesture bar")
    }

    @Test
    fun `the picker's rows and its search field stand beside the camera and above the gesture bar`() = sideways(ShellSamples.kindPicker) {
        val search = onNodeWithTag(PickerTags.SEARCH).getUnclippedBoundsInRoot()
        assertTrue(search.left >= 44.dp, "${search.left}")
        assertTrue(search.bottom <= 392.dp, "${search.bottom}")
        assertEquals(44.dp, onNodeWithTag(PickerTags.LIST).getUnclippedBoundsInRoot().left)
    }

    @Test
    fun `no name or code of a picker is cut in large text`() {
        val room = TextRoom(2f) { Pock8sTheme.type.mono }
        val inList = hasAnyAncestor(hasTestTag(PickerTags.LIST))
        val largeText = { state: ShellState, check: DesktopComposeUiTest.() -> Unit ->
            ScreenshotMatrix.renderWindow(320, 1300, fontScale = 2f, content = { ShellScreen(state, onIntent = {}) }, block = check)
        }
        largeText(ShellSamples.longNamespaces) { ShellSamples.LONG_NAMESPACES.forEach { room.assertWhole(this, it, inList) } }
        val small = TextRoom(2f) { Pock8sTheme.type.monoSmall }
        largeText(ShellSamples.longNamespaces) { small.assertWhole(this, "payments", hasAnyAncestor(hasTestTag(PickerTags.MY_ACCESS))) }
        largeText(ShellSamples.clusterPicker) {
            listOf("PRD", "STG", "LAB").forEach { code ->
                val node = onAllNodes(hasText(code) and inList, useUnmergedTree = true).onFirst().fetchSemanticsNode()
                assertTrue(node.standsOnOneLine(), code)
            }
        }
    }

    /** The clock of the status bar stands over the top of the window, on a tablet over the rail too. */
    @Test
    fun `the rail's first button stands below the status bar and its ground behind it`() =
        ScreenshotMatrix.renderWindow(1280, 800, content = {
            CompositionLocalProvider(LocalScreenEdges provides WindowInsets(top = 24.dp, bottom = 20.dp)) {
                ShellScreen(ShellSamples.listShown, onIntent = {})
            }
        }) {
            val home = onNodeWithTag(ContextTags.HOME).getUnclippedBoundsInRoot()
            assertTrue(home.top >= 24.dp, "Home at ${home.top}")
            val settings = onNodeWithContentDescription("Settings").getUnclippedBoundsInRoot()
            assertTrue(settings.bottom <= 780.dp, "Settings at ${settings.bottom}")
            val drawn = onRoot().captureToImage().toPixelMap()
            assertEquals(drawn[2, 790], drawn[2, 4], "the ground of the rail reaches the edge")
        }

    /** The gesture handle was drawn through the sentence of the activity panel. */
    @Test
    fun `the words of the activity panel stand above the system's bar and name only port-forwards`() =
        ScreenshotMatrix.renderWindow(1280, 800, content = {
            CompositionLocalProvider(LocalScreenEdges provides WindowInsets(top = 24.dp, bottom = 20.dp)) {
                ShellScreen(ShellSamples.listShown, onIntent = {})
            }
        }) {
            val panel = onNodeWithTag(ShellTags.ACTIVITY_PANEL).getUnclippedBoundsInRoot()
            assertEquals(800.dp, panel.bottom, "its ground reaches the edge")
            val sentence = onNodeWithText("No port-forward is running.", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(sentence.bottom <= 780.dp, "the sentence at $sentence")
            assertEquals(48.dp, panel.bottom - panel.top - 20.dp, "the room for a finger is above the bar")
        }

    /** As measured on a phone (Gboard, 411 dp high): below the clock and above the keyboard are 108 dp. */
    @Test
    fun `a typed name has its result above the keyboard of a phone held sideways`() =
        ScreenshotMatrix.renderWindow(923, 411, content = {
            CompositionLocalProvider(LocalScreenEdges provides WindowInsets(left = 52.dp, top = 52.dp, bottom = 24.dp)) {
                ShellScreen(ShellSamples.kindPicker, onIntent = {}, keyboard = WindowInsets(bottom = 251.dp))
            }
        }) {
            onNodeWithTag(PickerTags.SEARCH).performTextInput("deploy")
            waitForIdle()
            val list = onNodeWithTag(PickerTags.LIST).getUnclippedBoundsInRoot()
            assertTrue(list.bottom - list.top >= 40.dp, "the list has ${list.bottom - list.top}")
            val name = onAllNodes(hasText("deployments") and hasAnyAncestor(hasTestTag(PickerTags.LIST)), useUnmergedTree = true)
                .onFirst().getUnclippedBoundsInRoot()
            assertTrue(name.top >= list.top && name.bottom <= list.bottom, "$name in $list")
            assertTrue(onNodeWithTag(PickerTags.SEARCH).getUnclippedBoundsInRoot().bottom <= 160.dp, "above the keyboard")
            onNodeWithContentDescription("Close").assertIsDisplayed()
        }

    /** Of many matches one has room: the one that Enter takes, also when another was in view before the name was typed. */
    @Test
    fun `the result above the keyboard of a phone held sideways is the one that Enter takes`() = listOf("s", "n").forEach { typed ->
        val taken = mutableListOf<ShellIntent>()
        ScreenshotMatrix.renderWindow(923, 411, content = {
            CompositionLocalProvider(LocalScreenEdges provides WindowInsets(left = 52.dp, top = 52.dp, bottom = 24.dp)) {
                ShellScreen(ShellSamples.kindPicker, onIntent = taken::add, keyboard = WindowInsets(bottom = 251.dp))
            }
        }) {
            onNodeWithTag(PickerTags.LIST).performScrollToIndex(6)
            onNodeWithTag(PickerTags.SEARCH).performTextInput(typed)
            waitForIdle()
            onNodeWithTag(PickerTags.SEARCH).performImeAction()
            val kind = PickerValue.Kind(taken.filterIsInstance<ShellIntent.SelectKind>().single().kind)
            val list = onNodeWithTag(PickerTags.LIST).getUnclippedBoundsInRoot()
            val rows = SectionKind.entries.flatMap { onAllNodesWithTag(PickerTags.row(it, kind)).fetchSemanticsNodes() }
            assertTrue(
                rows.any {
                    it.layoutInfo.isPlaced && it.positionInRoot.y >= 0f && it.boundsInRoot.height > 20f
                },
                "$typed takes $kind, in no row of $list",
            )
        }
    }
}
