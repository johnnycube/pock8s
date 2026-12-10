package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.RowView
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.WallBudget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration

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

    /**
     * M3-4 needs 5,000 rows to stay smooth; their display models must build far inside one watch interval. The cost
     * is compared with that of 500 rows a moment earlier (linear work is 10 times, the limit is 25), so a busy
     * machine does not fail it and a pass that is quadratic in the rows does.
     */
    @Test
    fun fiveThousandRowsBuildWithinBudget() {
        val prefs = ListPrefs(sort = SortOrder(SortKey.Health))
        fun cost(rows: Int): Duration {
            val table = ListHarness.manyPods(rows)
            RowModels.build(table, RowView.apply(table, prefs))
            return WallBudget.bestOf { RowModels.build(table, RowView.apply(table, prefs)) }
        }

        val reference = cost(500)
        val elapsed = cost(5_000)

        WallBudget.assertScalesLikeReference("filter, sort and build of 5,000 rows", reference, elapsed, maxRatio = 25.0)
    }
}
