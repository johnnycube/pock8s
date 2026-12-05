package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.RowView
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

class RowModelsTest {
    @Test
    fun twoLineRowsComeFromTheServerColumns() {
        val row = RowModels.build(Fixtures.podTable(), listOf(Fixtures.podRow("api-1", restarts = 2))).single()

        assertEquals("1/1", row.primary)
        assertEquals(listOf("2 restarts", "5m"), row.secondary, "the Status column repeats the reason and the node is a wide column")
        assertEquals("Running", row.reason)
    }

    @Test
    fun crdPrinterColumnsGetTheSameTreatment() {
        val table = ListHarness.deploymentTable(ListHarness.deploymentRow("api"))
        val row = RowModels.build(table, table.rows).single()

        assertEquals("3/3", row.primary)
        assertEquals(listOf("3 up-to-date", "3 available", "14d"), row.secondary)
        assertEquals(listOf(0, 0, 0, 0, 0, 1, 1), RowModels.columns(table).map { it.priority })
    }

    @Test
    fun heldOrderKeepsPositionsAndAppendsNewRows() {
        val rows = RowModels.build(Fixtures.podTable(), listOf(Fixtures.podRow("c"), Fixtures.podRow("a"), Fixtures.podRow("d")))

        val held = RowOrder.hold(listOf("uid-shop-a", "uid-shop-b", "uid-shop-c"), rows)

        assertEquals(listOf("a", "c", "d"), held.map { it.ref.name })
    }

    /** M3-4 needs 5,000 rows to stay smooth; their display models must build far inside one watch interval. */
    @Test
    fun fiveThousandRowsBuildWithinBudget() {
        val table = ListHarness.manyPods(5_000)
        val prefs = ListPrefs(sort = SortOrder(SortKey.Health))
        RowModels.build(table, RowView.apply(table, prefs))

        val elapsed = measureTime { repeat(5) { RowModels.build(table, RowView.apply(table, prefs)) } } / 5

        assertTrue(elapsed < 250.milliseconds, "filter, sort and build of 5,000 rows took $elapsed")
    }
}
