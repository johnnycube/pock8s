package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.ui.layout.LocalPaneWish
import io.github.johnnycube.pock8s.ui.layout.PaneWish
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.standsOnOneLine
import kotlin.math.ceil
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
        val alone = listOf(600, 701, 720, 753, 800, 841, 960, 1192, 1512).map { it to 1f } + listOf(753 to 1.3f, 1192 to 2f)
        val beside = OPEN_WIDTHS.map { it to 1f }
        for ((size, open) in alone.map { it to false } + beside.map { it to true }) {
            val (width, fontScale) = size
            window(width, fontScale, open = open) {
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
        for ((width, open) in TABLE_WIDTHS.map { it to false } + OPEN_WIDTHS.map { it to true }) {
            val widths = headerWidths(width, open)
            assertTrue(widths.keys.containsAll(MAIN_HEADERS), "$width dp has ${widths.keys}")
            widths.forEach { (header, drawn) -> assertTrue(drawn >= whole.getValue(header) - 1, "$header at $width dp") }
        }
    }

    /** The width of each header's text, for those that stand; one that is cut is narrower. */
    private fun headerWidths(width: Int, open: Boolean = false): Map<String, Int> {
        val widths = mutableMapOf<String, Int>()
        window(width, open = open) {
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

    private fun DesktopComposeUiTest.width(pane: String): Int = onNodeWithTag(pane).fetchSemanticsNode().size.width

    /** Whether the list is a table; its headers sort it. */
    private fun DesktopComposeUiTest.table(): Boolean =
        onAllNodes(hasText("Restarts") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()

    /** A tablet of 1280 dp without the rail. The table takes from the detail what its main columns need, and no more. */
    @Test
    fun besideAnOpenObjectPodsWithUsageStayATable() {
        window(1192, open = true) {
            for (header in MAIN_HEADERS) onNode(hasText(header) and hasClickAction()).assertExists(header)
            assertEquals(776, width(LIST_PANE_TAG))
            assertEquals(415, width(DETAIL_PANE_TAG))
        }
        window(1192, state = ListFixtures.ready(ListFixtures.widePods), open = true) {
            for (header in MAIN_HEADERS - listOf("CPU", "Memory")) onNode(hasText(header) and hasClickAction()).assertExists(header)
            assertTrue(width(LIST_PANE_TAG) in 694..695, "the share: ${width(LIST_PANE_TAG)}")
        }
    }

    @Test
    fun belowTheLeastDetailWidthTheListKeepsItsShareAndHasRows() {
        window(1136, open = true) {
            assertTrue(!table())
            onNode(hasText("Sort: Name")).assertExists()
            assertTrue(width(LIST_PANE_TAG) <= 663, "the share: ${width(LIST_PANE_TAG)}")
        }
        window(1137, open = true) {
            assertTrue(table())
            assertEquals(360, width(DETAIL_PANE_TAG))
        }
    }

    @Test
    fun aLargeFontBesideAnOpenObjectHasRows() = window(1192, fontScale = 1.3f, open = true) {
        assertTrue(!table())
        onNode(hasText("Sort: Name")).assertExists()
        onNodeWithTag(DETAIL_PANE_TAG).assertExists()
    }

    @Test
    fun usageValuesThatArriveMoveNothing() {
        val ready = ListFixtures.widePodsWithUsage()
        var state by mutableStateOf(ready.copy(usage = UsageState.Loading))
        ScreenshotMatrix.renderWindow(1192, 900, content = {
            ResourceListScreen(state, onIntent = {}, selection = state.rows.first().ref, detailPane = ListFixtures.stubDetail)
        }) {
            // The headers come before the rows; those of the usage sort only once there are values.
            fun edges() = MAIN_HEADERS.map { onAllNodes(hasText(it)).fetchSemanticsNodes().first().boundsInRoot.left }
            val before = edges() to width(LIST_PANE_TAG)
            state = ready
            waitForIdle()
            assertEquals(before, edges() to width(LIST_PANE_TAG))
        }
    }

    @Test
    fun closingTheObjectGivesTheTableItsWideColumnsBack() {
        val state = ListFixtures.widePodsWithUsage()
        var open by mutableStateOf(true)
        ScreenshotMatrix.renderWindow(1512, 900, content = {
            val selection = state.rows.first().ref.takeIf { open }
            ResourceListScreen(state, onIntent = {}, selection = selection, detailPane = ListFixtures.stubDetail)
        }) {
            onNode(hasText("Readiness Gates") and hasClickAction()).assertDoesNotExist()
            open = false
            waitForIdle()
            onNode(hasText("Readiness Gates") and hasClickAction()).assertExists()
        }
    }

    /** The shell divides the window for a detail it shows itself, and asks the list what its table needs. */
    @Test
    fun theListTellsTheShellWhatItsTableNeeds() {
        val wish = PaneWish()
        val ready = ListFixtures.widePodsWithUsage()
        var state by mutableStateOf<ResourceListState?>(ready)
        val content = @Composable {
            CompositionLocalProvider(LocalPaneWish provides wish) { state?.let { ResourceListScreen(it, onIntent = {}) } }
        }
        ScreenshotMatrix.renderWindow(1192, 900, content = content) {
            assertEquals(776, ceil(wish.listLeast!!.value).toInt())
            state = ListFixtures.forbidden()
            waitForIdle()
            assertEquals(null, wish.listLeast, "a list without rows")
            state = ready
            waitForIdle()
            assertEquals(776, ceil(wish.listLeast!!.value).toInt())
            state = null
            waitForIdle()
            assertEquals(null, wish.listLeast, "a list that went")
        }
        state = ready
        ScreenshotMatrix.renderWindow(800, 900, content = content) { assertEquals(null, wish.listLeast, "a medium window") }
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

        /** Widths at which they are a table beside an open object. */
        val OPEN_WIDTHS = listOf(1137, 1192, 1280)
        val MAIN_HEADERS = listOf("Ready", "Status", "Restarts", "Age", "CPU", "Memory")
        val HEADERS = MAIN_HEADERS + listOf("IP", "Node", "Nominated Node", "Readiness Gates")
    }
}
