package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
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
}
