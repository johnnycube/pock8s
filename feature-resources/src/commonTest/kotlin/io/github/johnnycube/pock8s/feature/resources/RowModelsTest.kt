package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ColumnSource
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.RowView
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.WallBudget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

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
     * 5,000 rows must stay smooth; their display models must build far inside one watch interval. The cost is compared
     * with that of 500 rows a moment earlier (linear work is 10 times, the limit is 25), so a busy machine does not
     * fail it and a pass that is quadratic in the rows does.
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

    /** A descriptor column named like a server column it does not replace gets a suffix: neither is dropped. */
    @Test
    fun aDescriptorColumnThatClashesWithAServerColumnIsToldApart() {
        val table = Fixtures.widgetTable(Fixtures.widgetRow("a")).let { table ->
            table.copy(
                columns = table.columns + TableColumn("age", "string", source = ColumnSource.DESCRIPTOR, cellFormat = CellFormat.AGE),
            )
        }
        val columns = RowModels.columns(table)
        assertEquals(listOf("Name", "Ready", "Age", "age (2)"), columns.map { it.name })
        assertEquals("descriptor:age", columns.last().key)
    }

    /** An age from a descriptor is kept as a time, so it follows the clock and stays off line two's texts. */
    @Test
    fun aDescriptorAgeIsATimeAndAStatusCellIsItsWordOnly() {
        val synced = Fixtures.Now - 3.minutes
        val table = Fixtures.widgetTable(
            Fixtures.widgetRow("a").let { it.copy(cells = it.cells + listOf(CellValue.Time(synced), CellValue.Text("Unknown"))) },
        ).let { table ->
            table.copy(
                columns = table.columns + listOf(
                    TableColumn("Synced", "string", source = ColumnSource.DESCRIPTOR, cellFormat = CellFormat.AGE),
                    TableColumn("Healthy", "string", source = ColumnSource.DESCRIPTOR, cellFormat = CellFormat.STATUS),
                ),
            )
        }
        val row = RowModels.build(table, table.rows).single()
        assertEquals(mapOf(3 to synced), row.times)
        // Whether True is good depends on the condition (Stalled=True is not), so a cell has no glyph.
        assertEquals("Unknown", row.cells[4])
        assertEquals("True", row.primary, "the server's own column on line one stays bare")
        assertTrue(row.secondary.none { it.contains("Z") }, "no raw timestamp on line two: ${row.secondary}")
    }

    /** A name spoken in a state description is cleaned and capped as `UntrustedText` draws it. */
    @Test
    fun aSpokenNameIsCleanedAndCapped() {
        assertEquals("Ready", spokenName("Ready"))
        assertEquals("a‹U+202E›b", spokenName("a\u202Eb"))
        assertEquals("a‹U+0007›b", spokenName("a\u0007b"))
        assertEquals("x".repeat(40) + "…", spokenName("x".repeat(100)))
    }

    /** "2 revision" is no plural and no name: a revision has a number, restarts have a count. */
    @Test
    fun aRevisionIsNamedAndRestartsAreCounted() {
        val base = Fixtures.podTable(Fixtures.podRow("web"))
        val table = base.copy(
            columns = listOf("Name", "Ready", "Revision", "Restarts").map { base.columns.first().copy(name = it, priority = 0) },
            rows = base.rows.map {
                it.copy(cells = listOf(CellValue.Text("web"), CellValue.Text("True"), CellValue.Integer(2), CellValue.Integer(2)))
            },
        )
        assertEquals(listOf("revision 2", "2 restarts"), RowModels.build(table, table.rows).single().secondary)
    }
}
