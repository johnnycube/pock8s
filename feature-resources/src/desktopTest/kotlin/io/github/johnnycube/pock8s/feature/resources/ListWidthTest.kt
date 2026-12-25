package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.standsOnOneLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a list shows between the widths of the screenshot matrix: as many columns as can be read, or a phone's rows. */
@OptIn(ExperimentalTestApi::class)
class ListWidthTest {
    private fun window(
        width: Int,
        fontScale: Float = 1f,
        state: ResourceListState = ListFixtures.widePodsWithUsage(),
        open: Boolean = false,
        block: DesktopComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.renderWindow(width, 900, fontScale = fontScale, content = {
        val selection = state.rows.first().ref.takeIf { open }
        ResourceListScreen(state, onIntent = {}, selection = selection, detailPane = ListFixtures.stubDetail)
    }, block = block)

    /** Regression: at 720 dp a pod with 85m CPU showed 8. In the table's cells and in the usage of a phone's rows. */
    @Test
    fun noWidthCutsAUsageValue() {
        for ((width, fontScale) in listOf(600, 701, 720, 753, 800, 841, 960, 1192, 1512).map {
            it to 1f
        } + listOf(753 to 1.3f, 1192 to 2f)) {
            window(width, fontScale) {
                val cells = onAllNodesWithTag(USAGE_CELL_TAG, useUnmergedTree = true).fetchSemanticsNodes()
                assertTrue(cells.size >= 3, "usage at $width dp")
                cells.filter { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text?.isNotEmpty() == true }
                    .forEach { assertTrue(it.standsOnOneLine(), "${it.config[SemanticsProperties.Text]} at $width dp, font $fontScale") }
            }
        }
    }

    /** The headers that stand can be read; the wide columns that do not fit are left out. */
    @Test
    fun noWidthCutsAHeaderOfTheTable() {
        val whole = headerWidths(2400)
        assertEquals(HEADERS.toSet(), whole.keys)
        for (width in TABLE_WIDTHS) {
            val widths = headerWidths(width)
            assertTrue(widths.keys.containsAll(MAIN_HEADERS), "$width dp has ${widths.keys}")
            widths.forEach { (header, drawn) -> assertTrue(drawn >= whole.getValue(header) - 1, "$header at $width dp") }
        }
    }

    /** The width of each header's text, for those that stand; one that is cut is narrower. */
    private fun headerWidths(width: Int): Map<String, Int> {
        val widths = mutableMapOf<String, Int>()
        window(width) {
            for (header in HEADERS) {
                val text = hasText(header) and hasAnyAncestor(hasClickAction())
                onAllNodes(text, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { widths[header] = it.size.width }
            }
        }
        return widths
    }

    /** Also without a table the list has the room of the empty pane; an object that is opened stands beside it. */
    @Test
    fun aWindowTooNarrowForTheTableHasAPhonesRowsWithTheSortMenu() {
        for (open in listOf(false, true)) {
            for (width in listOf(640, 753)) {
                window(width, open = open) {
                    onNode(hasText("Restarts") and hasClickAction()).assertDoesNotExist()
                    onNode(hasText("Sort: Name")).assertExists()
                    onAllNodesWithTag(DETAIL_PANE_TAG).assertCountEquals(if (open) 1 else 0)
                    val list = onNodeWithTag(LIST_PANE_TAG).fetchSemanticsNode().size.width
                    if (open) assertTrue(list <= width / 2, "$list of $width dp") else assertEquals(width, list)
                }
            }
        }
    }

    /** A tablet of 1280 dp without the rail. The table stays beside an open object where its main columns fit in the list's share. */
    @Test
    fun besideAnOpenObjectPodsAreATableWithoutUsageAndAPhonesRowsWithIt() {
        window(1192, state = ListFixtures.ready(ListFixtures.widePods), open = true) {
            for (header in MAIN_HEADERS - listOf("CPU", "Memory")) onNode(hasText(header) and hasClickAction()).assertExists(header)
            onNodeWithTag(DETAIL_PANE_TAG).assertExists()
        }
        window(1192, open = true) {
            onNode(hasText("Restarts") and hasClickAction()).assertDoesNotExist()
            onNode(hasText("Sort: Name")).assertExists()
            onNodeWithTag(DETAIL_PANE_TAG).assertExists()
        }
    }

    /** The empty pane gives its room to the table. */
    @Test
    fun aVeryWideWindowShowsEveryColumnWhileNoObjectIsOpen() = window(1512) {
        for (header in listOf("Restarts", "IP", "Node", "Nominated Node", "Readiness Gates", "CPU", "Memory")) {
            onNode(hasText(header) and hasClickAction()).assertExists(header)
        }
        onNodeWithTag(DETAIL_PANE_TAG).assertDoesNotExist()
    }

    @Test
    fun aTableThatFitsBesideThePaneLeavesItThere() = ScreenshotMatrix.renderWindow(1280, 900, content = {
        ResourceListScreen(ListFixtures.ready(), onIntent = {}, detailPane = ListFixtures.stubDetail)
    }) {
        onNode(hasText("Node") and hasClickAction()).assertExists()
        onNodeWithTag(DETAIL_PLACEHOLDER_TAG).assertExists()
    }

    @Test
    fun aHeaderIsATouchTargetHigh() = window(1512) {
        val height = onNode(hasText("Restarts") and hasClickAction()).fetchSemanticsNode().size.height
        assertEquals(48, height)
    }

    private companion object {
        /** Widths at which the pods of the fixture are a table while no object is open. */
        val TABLE_WIDTHS = listOf(800, 841, 960, 1192, 1512)
        val MAIN_HEADERS = listOf("Ready", "Status", "Restarts", "Age", "CPU", "Memory")
        val HEADERS = MAIN_HEADERS + listOf("IP", "Node", "Nominated Node", "Readiness Gates")
    }
}
