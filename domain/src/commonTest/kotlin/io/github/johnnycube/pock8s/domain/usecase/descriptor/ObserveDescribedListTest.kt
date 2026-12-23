package io.github.johnnycube.pock8s.domain.usecase.descriptor

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.descriptor.BrokenDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortColumn
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ColumnSource
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.WallBudget
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class ObserveDescribedListTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val session = sessions.session(cluster)
    private val shop = NamespaceScope.Named("shop")
    private val widget = Fixtures.widgets.groupKind
    private val keep = setOf(ObjectPath.of("spec", "size"), ObjectPath.of("status", "phase"))

    private val entry = ComfortEntry(
        widget,
        "widget",
        DescriptorOrigin.BUILT_IN,
        "flux pack",
        columns = listOf(
            ComfortColumn("Phase", CellFormat.STATUS, replaces = "Ready", primary = true),
            ComfortColumn("Size", CellFormat.NUMBER),
        ),
    )
    private val runtime = FakeDescriptorRuntime(ComfortCatalog(listOf(entry), revision = 1)).apply {
        kept[widget] = keep
        reader = { _, content -> readWidget(content) }
    }
    private val observe = ObserveDescribedList(sessions, runtime, ObserveResourceList(sessions, TestTime()))
    private val query = ListQuery(widget, shop)

    /** What the widget descriptor reads: phase and size, health from the phase. */
    private fun readWidget(content: FieldNode.Fields): ComfortReading {
        val phase = (content.at("status", "phase") as? FieldNode.Text)?.value.orEmpty()
        val size = (content.at("spec", "size") as? FieldNode.Numeric)?.literal.orEmpty()
        val health = when (phase) {
            "Running" -> HealthState.HEALTHY
            "Failed" -> HealthState.FAILED
            else -> null
        }
        return ComfortReading(cells = listOf(phase, size), health = health)
    }

    @Test
    fun aKindWithoutADescriptorIsTheGenericListAndKeepsNothing() = runTest {
        runtime.publish(ComfortCatalog(revision = 1))
        session.discovery.ready(Fixtures.catalog)
        val table = Fixtures.widgetTable(Fixtures.widgetRow("blue"))
        session.resources.table(widget, shop).value = ListState.Ready(table)
        observe(cluster, query).test {
            assertEquals(DescribedList(ListState.Ready(table), KindComfort.None), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(emptySet(), session.resources.watchKeeps.last())
        assertEquals(0, runtime.readCount)
    }

    @Test
    fun descriptorColumnsFollowTheServerColumnsAndTheReplacedOneMovesToTheWideSet() = runTest {
        session.discovery.ready(Fixtures.catalog)
        session.resources.table(widget, shop).value = ListState.Ready(Fixtures.widgetTable(Fixtures.widgetRow("blue", size = 3)))
        observe(cluster, query).test {
            val described = awaitItem()
            assertEquals(KindComfort.Applied(entry), described.comfort)
            val table = assertIs<ListState.Ready>(described.state).table
            assertEquals(
                listOf(
                    TableColumn("Name", "string"),
                    TableColumn("Ready", "string", priority = 1, replacedBy = "Phase"),
                    TableColumn("Age", "string"),
                    TableColumn("Phase", "string", source = ColumnSource.DESCRIPTOR, primary = true, cellFormat = CellFormat.STATUS),
                    TableColumn("Size", "number", source = ColumnSource.DESCRIPTOR, cellFormat = CellFormat.NUMBER),
                ),
                table.columns,
            )
            val row = table.rows.single()
            // The server's cells stay where they were; the descriptor's are typed.
            assertEquals(CellValue.Text("True"), table.cell(row, "Ready"))
            assertEquals(CellValue.Text("Running"), table.cell(row, "descriptor:Phase"))
            assertEquals(CellValue.Integer(3), table.cell(row, "descriptor:Size"))
            // The descriptor's rule wins over the generic verdict.
            assertEquals(HealthVerdict(HealthState.HEALTHY), row.health)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(keep, session.resources.watchKeeps.last())
    }

    /** M6-2's acceptance test, in the domain: a broken descriptor gives the generic list, with the problem beside it. */
    @Test
    fun aBrokenDescriptorGivesTheGenericListAndSaysWhy() = runTest {
        val broken =
            BrokenDescriptor(
                DescriptorOrigin.USER,
                "mine.yaml",
                0,
                "mine",
                widget,
                DescriptorProblem(DescriptorProblem.Code.YAML_SYNTAX, line = 12),
            )
        runtime.publish(ComfortCatalog(listOf(entry), broken = listOf(broken), revision = 2))
        session.discovery.ready(Fixtures.catalog)
        val table = Fixtures.widgetTable(Fixtures.widgetRow("blue"))
        session.resources.table(widget, shop).value = ListState.Ready(table)
        observe(cluster, query).test {
            assertEquals(DescribedList(ListState.Ready(table), KindComfort.Broken(broken)), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(emptySet(), session.resources.watchKeeps.last())
        assertEquals(0, runtime.readCount)
    }

    @Test
    fun aDescriptorForOtherVersionsGivesTheGenericListAndSaysWhy() = runTest {
        val old = entry.copy(versions = setOf("v1beta2"))
        runtime.publish(ComfortCatalog(listOf(old), revision = 2))
        session.discovery.ready(Fixtures.catalog)
        val table = Fixtures.widgetTable(Fixtures.widgetRow("blue"))
        session.resources.table(widget, shop).value = ListState.Ready(table)
        observe(cluster, query).test {
            assertEquals(DescribedList(ListState.Ready(table), KindComfort.Mismatch(old, "v1")), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(0, runtime.readCount)
    }

    /** 0.5 design, section 6: whatever a descriptor asks, a Secret's list keeps nothing. */
    @Test
    fun aSecretsListKeepsNothingWhateverTheRuntimeSays() = runTest {
        runtime.publish(ComfortCatalog(listOf(entry.copy(kind = GroupKind.SECRET)), revision = 2))
        runtime.kept[GroupKind.SECRET] = setOf(ObjectPath.of("data"))
        session.discovery.ready(Fixtures.catalog)
        session.resources.table(GroupKind.SECRET, shop).value = ListState.Ready(ResourceTable(Fixtures.secrets, emptyList(), emptyList()))
        observe(cluster, ListQuery(GroupKind.SECRET, shop)).test {
            awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(emptySet(), session.resources.watchKeeps.last())
    }

    @Test
    fun theCatalogLoadingLaterStartsTheListAgainWithItsDescriptor() = runTest {
        runtime.publish(ComfortCatalog.Empty)
        session.discovery.ready(Fixtures.catalog)
        session.resources.table(widget, shop).value = ListState.Ready(Fixtures.widgetTable(Fixtures.widgetRow("blue")))
        observe(cluster, query).test {
            val before = awaitItem()
            assertEquals(false, before.catalogLoaded)
            assertEquals(KindComfort.None, before.comfort)
            runtime.publish(ComfortCatalog(listOf(entry), revision = 1))
            val after = awaitItem()
            assertEquals(true, after.catalogLoaded)
            assertEquals(5, assertIs<ListState.Ready>(after.state).table.columns.size)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(listOf(emptySet(), keep), session.resources.watchKeeps)
    }

    /** A2 review L6: a failed load ends the wait, the list stays generic and says why. */
    @Test
    fun aFailedLoadLeavesTheGenericListAndSaysSo() = runTest {
        runtime.publish(ComfortCatalog.Empty)
        session.discovery.ready(Fixtures.catalog)
        session.resources.table(widget, shop).value = ListState.Ready(Fixtures.widgetTable(Fixtures.widgetRow("blue")))
        observe(cluster, query).test {
            assertEquals(false, awaitItem().catalogFailed)
            runtime.loadFailed()
            val failed = awaitItem()
            assertEquals(true, failed.catalogFailed)
            assertEquals(true, failed.catalogLoaded)
            assertEquals(KindComfort.None, failed.comfort)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** 0.5 design, section 3: one changed row among 5,000 is read once; an unchanged snapshot is not read at all. */
    @Test
    fun onlyChangedRowsAreReadAgain() {
        val description = ListDescription(runtime, widget, "v1", KindComfort.Applied(entry))
        val rows = (1..5_000).map { Fixtures.widgetRow("w$it") }
        description.describe(ListState.Ready(Fixtures.widgetTable(*rows.toTypedArray())), loaded = true)
        assertEquals(5_000, runtime.readCount)
        // A new snapshot with the same objects, rebuilt by the gateway (new row objects, same resourceVersion).
        val rebuilt = (1..5_000).map { Fixtures.widgetRow("w$it") }
        description.describe(ListState.Ready(Fixtures.widgetTable(*rebuilt.toTypedArray())), loaded = true)
        assertEquals(5_000, runtime.readCount)
        val changed = rebuilt.toMutableList().apply { this[42] = Fixtures.widgetRow("w43", phase = "Failed", resourceVersion = "2") }
        val table = assertIs<ListState.Ready>(
            description.describe(ListState.Ready(Fixtures.widgetTable(*changed.toTypedArray())), loaded = true).state,
        ).table
        assertEquals(5_001, runtime.readCount)
        assertEquals(HealthState.FAILED, table.rows[42].health.state)
        assertEquals(CellValue.Text("Failed"), table.cell(table.rows[42], "descriptor:Phase"))
        assertEquals(HealthState.HEALTHY, table.rows[41].health.state)
    }

    /**
     * A2 re-review, item 6: the generic verdict depends on the time (a Pod pending too long turns to a warning). A row at
     * the same resourceVersion is not read again, but where no rule of the descriptor matched its health follows the new
     * generic verdict, and where one matched the generic reason is judged again.
     */
    @Test
    fun aRowAtTheSameVersionTakesTheNewGenericHealth() {
        val description = ListDescription(runtime, widget, "v1", KindComfort.Applied(entry))
        val first = listOf(
            Fixtures.widgetRow("pending", phase = "Pending", state = HealthState.PROGRESSING),
            Fixtures.widgetRow("unread", state = HealthState.PROGRESSING).copy(kept = null, keptTooLarge = true),
        )
        description.describe(ListState.Ready(Fixtures.widgetTable(*first.toTypedArray())), loaded = true)
        val reads = runtime.readCount
        val later = listOf(
            Fixtures.widgetRow("pending", phase = "Pending", state = HealthState.WARNING),
            Fixtures.widgetRow("unread", state = HealthState.WARNING).copy(kept = null, keptTooLarge = true),
        )
        val described = description.describe(ListState.Ready(Fixtures.widgetTable(*later.toTypedArray())), loaded = true)
        assertEquals(reads, runtime.readCount, "not read again")
        val table = assertIs<ListState.Ready>(described.state).table
        assertEquals(listOf(HealthState.WARNING, HealthState.WARNING), table.rows.map { it.health.state })
        assertEquals(CellValue.Text("Pending"), table.cell(table.rows[0], "descriptor:Phase"))
        assertEquals(1, described.unread)
    }

    @Test
    fun readingFiveThousandRowsScalesLikeFiveHundred() {
        fun table(size: Int) = Fixtures.widgetTable(*(1..size).map { Fixtures.widgetRow("w$it") }.toTypedArray())
        val small = table(500)
        val big = table(5_000)
        fun firstSync(table: ResourceTable) {
            ListDescription(runtime, widget, "v1", KindComfort.Applied(entry)).describe(ListState.Ready(table), loaded = true)
        }
        firstSync(small)
        val reference = WallBudget.bestOf { firstSync(small) }
        val measured = WallBudget.bestOf { firstSync(big) }
        WallBudget.assertScalesLikeReference("first sync of a described list", reference, measured, maxRatio = 30.0)
    }

    /** 0.5 design, section 3: a row past the node budget or too large to keep is counted, never half read. */
    @Test
    fun rowsTheDescriptorCannotReadAreCountedAndKeepTheirGenericHealth() {
        runtime.reader = { _, content ->
            if ((content.at("status", "phase") as? FieldNode.Text)?.value ==
                "Huge"
            ) {
                ComfortReading(overBudget = true)
            } else {
                readWidget(content)
            }
        }
        val description = ListDescription(runtime, widget, "v1", KindComfort.Applied(entry))
        val tooLarge = Fixtures.widgetRow("big", state = HealthState.WARNING).copy(kept = null, keptTooLarge = true)
        val over = Fixtures.widgetRow("over", phase = "Huge", state = HealthState.PROGRESSING)
        val described = description.describe(
            ListState.Ready(Fixtures.widgetTable(tooLarge, over, Fixtures.widgetRow("fine"))),
            loaded = true,
        )
        assertEquals(2, described.unread)
        val table = assertIs<ListState.Ready>(described.state).table
        assertEquals(listOf(HealthState.WARNING, HealthState.PROGRESSING, HealthState.HEALTHY), table.rows.map { it.health.state })
        assertEquals(CellValue.Missing, table.cell(table.rows[1], "descriptor:Phase"))
    }

    @Test
    fun cellsAreTypedByTheColumnsFormat() {
        assertEquals(CellValue.Integer(12), ListDescription.cellOf("12", CellFormat.NUMBER))
        assertEquals(CellValue.Decimal(1.5), ListDescription.cellOf("1.5", CellFormat.NUMBER))
        assertEquals(CellValue.Text("many"), ListDescription.cellOf("many", CellFormat.NUMBER))
        // A whole number beyond a Long (an IPv6 pool's free addresses, written from a big integer) stays exact,
        // never a rounded "1.8446744073709552E19".
        assertEquals(CellValue.LargeInteger("18446744073709551614"), ListDescription.cellOf("18446744073709551614", CellFormat.NUMBER))
        assertEquals(CellValue.LargeInteger("-18446744073709551614"), ListDescription.cellOf("-18446744073709551614", CellFormat.NUMBER))
        assertEquals(CellValue.Integer(Long.MAX_VALUE), ListDescription.cellOf("9223372036854775807", CellFormat.NUMBER))
        assertEquals(CellValue.Flag(true), ListDescription.cellOf("true", CellFormat.FLAG))
        assertEquals(CellValue.Time(Instant.parse("2026-12-01T08:00:00Z")), ListDescription.cellOf("2026-12-01T08:00:00Z", CellFormat.AGE))
        assertEquals(CellValue.Text("yesterday"), ListDescription.cellOf("yesterday", CellFormat.AGE))
        assertEquals(CellValue.Missing, ListDescription.cellOf("", CellFormat.TEXT))
        assertEquals(CellValue.Text("True"), ListDescription.cellOf("True", CellFormat.STATUS))
    }

    @Test
    fun theGenericReasonStaysOnlyWhereTheDescriptorAgrees() {
        val generic = HealthVerdict(HealthState.FAILED, "ReconciliationFailed")
        assertEquals(generic, ListDescription.health(ComfortReading(health = HealthState.FAILED), generic))
        assertEquals(HealthVerdict(HealthState.SUSPENDED), ListDescription.health(ComfortReading(health = HealthState.SUSPENDED), generic))
        assertEquals(generic, ListDescription.health(ComfortReading(), generic))
    }

    /** A name clash without `replaces` keeps both; Name itself is never replaced. */
    @Test
    fun nameIsNeverReplacedAndAClashKeepsBothColumns() {
        val clash = entry.copy(
            columns = listOf(ComfortColumn("Ready", CellFormat.TEXT), ComfortColumn("Title", CellFormat.TEXT, replaces = "Name")),
        )
        val columns = ListDescription.columns(Fixtures.widgetColumns, clash)
        assertEquals(Fixtures.widgetColumns, columns.take(3))
        assertEquals(listOf("Ready", "descriptor:Ready", "descriptor:Title"), columns.drop(1).filter { it.name != "Age" }.map { it.key })
    }
}
