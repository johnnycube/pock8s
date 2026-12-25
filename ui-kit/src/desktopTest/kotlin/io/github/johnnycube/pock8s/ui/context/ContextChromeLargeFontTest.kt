package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The rail and the breadcrumb of a wide window at a large font size: they grow with the text and cut nothing off. */
@OptIn(ExperimentalTestApi::class)
class ContextChromeLargeFontTest {
    private val prod = ClusterBadge(ClusterId("prod"), "PRD", "production-eu-west-1", Environment.PRODUCTION, readOnly = true)
    private val pods = KindBadge(GroupKind.POD, "po", "pods")
    private val crumbs = listOf("gateway", "replicasets", "gateway-7d9f8", "pods of it", "gateway-x2k4q").map(::Crumb)
    private val state = ContextBarState(prod, NamespaceScope.Named("payments"), pods)

    private fun chrome(fontScale: Float, crumbs: List<Crumb> = emptyList(), check: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.renderWindow(1280, 800, fontScale = fontScale, content = {
            Row {
                ContextRail(state, RailState(listOf(prod), listOf(pods)), ContextBarActions())
                Box(Modifier.weight(1f)) {
                    ContextBreadcrumb(state.copy(crumbs = crumbs), ContextBarActions(), Modifier.testTag(BREADCRUMB))
                }
            }
        }, block = check)

    private fun DesktopComposeUiTest.bounds(tag: String): DpRect = onNodeWithTag(tag).getUnclippedBoundsInRoot()

    /** The rail has a command button of its own. */
    private fun DesktopComposeUiTest.commandField(): DpRect =
        onNode(hasTestTag(ContextTags.COMMAND) and hasAnyAncestor(hasTestTag(BREADCRUMB))).getUnclippedBoundsInRoot()

    @Test
    fun aClusterTileGrowsWithItsNameAtTwiceTheFontSize() {
        chrome(1f) { assertEquals(56.dp, bounds(ContextTags.railCluster("PRD")).height) }
        chrome(2f) {
            val tile = bounds(ContextTags.railCluster("PRD"))
            // The code, and two lines of the name.
            assertTrue(tile.height >= 90.dp, "is ${tile.height}")
            assertEquals(72.dp, tile.width)
        }
    }

    @Test
    fun aKindTileIsAtLeastFortyEightHigh() = listOf(1f, 2f).forEach { fontScale ->
        chrome(fontScale) { assertTrue(bounds(ContextTags.railKind("po")).height >= 48.dp, "at $fontScale") }
    }

    @Test
    fun theBreadcrumbGrowsAndItsLastCrumbIsInsideTheWindow() {
        chrome(1f) { assertEquals(60.dp, bounds(BREADCRUMB).height, "the row and the environment's band") }
        chrome(2f, crumbs) {
            val bar = bounds(BREADCRUMB)
            assertTrue(bar.height > 100.dp, "two lines or more, is ${bar.height}")
            val command = commandField()
            crumbs.forEach { crumb ->
                val text = onNodeWithText(crumb.label, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue(text.width > 40.dp, "${crumb.label} is ${text.width} wide")
                assertTrue(text.left >= bar.left && text.right <= command.left, "${crumb.label} ends at ${text.right}")
                assertTrue(text.top >= bar.top && text.bottom <= bar.bottom, "${crumb.label} is from ${text.top} to ${text.bottom}")
            }
        }
    }

    @Test
    fun theCommandFieldIsFortyEightHigh() = listOf(1f, 2f).forEach { fontScale ->
        chrome(fontScale) { assertTrue(commandField().height >= 48.dp, "at $fontScale") }
    }

    private companion object {
        const val BREADCRUMB = "breadcrumb"
    }
}
