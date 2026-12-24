package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource

/** Emulator walk F6: "12s" and "(12s ago)" stood still for as long as the list was open. */
@OptIn(ExperimentalTestApi::class)
class RunningAgesTest {
    private val start = Fixtures.Now
    private val read = TestTimeSource().markNow()
    private val columns = listOf("Name", "Ready", "Status", "Restarts", "Age")

    private fun table(age: String, restarts: String, read: ComparableTimeMark = this.read): ResourceTable {
        val row = Fixtures.podRow("api-1").copy(
            cells = listOf("api-1", "1/1", "Running", restarts, age).map(CellValue::Text),
            since = mapOf(3 to read - 12.seconds, 4 to read - 112.seconds),
        )
        val base = Fixtures.podTable(row)
        return base.copy(columns = columns.map { name -> base.columns.first().copy(name = name) })
    }

    @Test
    fun theAgesRunAtEveryWidthAndTheListIsNotDrawnAgain() = ScreenshotSize.entries.forEach { size ->
        val time = TestTimeSource()
        val read = time.markNow()
        var now by mutableStateOf(start)
        var lists = 0
        val state = ListFixtures.ready(table("112s", "3 (12s ago)", read))
        ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = {
            lists++
            ResourceListScreen(state, onIntent = {}, clock = { now })
        }) {
            onNodeWithText("3 (12s ago)", substring = true).assertExists()
            onNodeWithText("112s", substring = true).assertExists()
            val composed = composedDuring {
                time += 33.seconds
                now = start + 33.seconds
                waitForIdle()
            }
            assertTrue(composed.any { it == "RunningText" || it == "ticking" }, "$size: the trace works: $composed")
            assertEquals(emptySet(), composed - setOf("RunningText", "ticking"), "$size: rows and cells are not composed for a second")
            onNodeWithText("3 (45s ago)", substring = true).assertExists("$size")
            onNodeWithText("2m25s", substring = true).assertExists("$size")
        }
        assertEquals(1, lists, "$size: a second composes the ages and nothing above them")
    }

    /** The composables of this package that run while [block] does, by the trace markers the compiler puts into each. */
    @OptIn(InternalComposeTracingApi::class)
    private fun composedDuring(block: () -> Unit): Set<String> {
        val seen = mutableSetOf<String>()
        // The tracer cannot be taken back: it says no trace runs once the block is done.
        var running = true
        Composer.setTracer(
            object : CompositionTracer {
                override fun isTraceInProgress(): Boolean = running

                override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                    val name = info.substringBefore(' ')
                    if (name.startsWith(PACKAGE)) seen += name.removePrefix(PACKAGE)
                }

                override fun traceEventEnd() = Unit
            },
        )
        try {
            block()
        } finally {
            running = false
        }
        return seen.toSet()
    }

    @Test
    fun withoutAClockTheServersWordsStay() = ScreenshotMatrix.render(
        ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
        content = { ResourceListScreen(ListFixtures.ready(table("112s", "3 (12s ago)")), onIntent = {}) },
    ) {
        onNodeWithText("3 (12s ago) · 112s", substring = true).assertExists()
    }

    @Test
    fun whatIsNoAgeIsLeftAlone() {
        listOf("12s", "5m12s", "3h", "2d4h", "3 (2m ago)", "1 (3d5h ago)").forEach { assertTrue(RunningAges.runs(it), it) }
        listOf("<unknown>", "<none>", "", "0", "3", "v1.2", "Running (ago)").forEach { assertFalse(RunningAges.runs(it), it) }
        val row = RowModels.build(table("<unknown>", "0"), table("<unknown>", "0").rows).single()
        assertTrue(row.since.isEmpty() && row.secondarySince.isEmpty())
    }

    /**
     * A wide column goes when the detail opens beside the list, and every cell after it stands one place further left: the
     * cell drawn there was still the one of the column before.
     */
    @Test
    fun eachCellStaysUnderItsHeaderWhenTheDetailOpensAndCloses() {
        val row = Fixtures.podRow("api-1").copy(
            cells = listOf("api-1", "1/1", "a wide cell", "3 (12s ago)", "112s").map(CellValue::Text),
            since = mapOf(3 to read - 12.seconds, 4 to read - 112.seconds),
        )
        val base = Fixtures.podTable(row)
        val names = listOf("Name", "Ready", "Middle", "Restarts", "Age")
        val table = base.copy(
            columns = names.map { name -> base.columns.first().copy(name = name, priority = if (name == "Middle") 1 else 0) },
        )
        listOf<(() -> Instant)?>(null, { start }).forEach { clock ->
            var selection by mutableStateOf<ObjectRef?>(null)
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = {
                val state = ListFixtures.ready(table)
                ResourceListScreen(state, onIntent = {}, selection = selection, detailPane = ListFixtures.stubDetail, clock = clock)
            }) {
                fun under(header: String, cell: String) {
                    val top = onNodeWithText(header).getUnclippedBoundsInRoot()
                    val below = onNodeWithText(cell, useUnmergedTree = true).getUnclippedBoundsInRoot()
                    assertTrue(abs((top.left - below.left).value) < 12f, "$cell at ${below.left}, $header at ${top.left}")
                }
                listOf(null, row.ref, null).forEach { open ->
                    selection = open
                    waitForIdle()
                    if (open == null) under("Middle", "a wide cell") else onNodeWithText("a wide cell").assertDoesNotExist()
                    under("Ready", "1/1")
                    under("Restarts", "3 (12s ago)")
                    under("Age", "112s")
                }
            }
        }
    }

    private companion object {
        const val PACKAGE = "io.github.johnnycube.pock8s.feature.resources."
    }
}
