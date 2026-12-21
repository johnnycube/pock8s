package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.descriptor.BrokenDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortColumn
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The list's ViewModel with a descriptor (backlog M6-2): columns, typed sort, the lost sort, comfort and unread rows. */
@OptIn(ExperimentalCoroutinesApi::class)
class DescribedListViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = ListHarness()
    private val widget = Fixtures.widgets.groupKind
    private val entry = ComfortEntry(
        widget,
        "widget-pack",
        DescriptorOrigin.BUILT_IN,
        "flux pack",
        columns = listOf(ComfortColumn("Size", CellFormat.NUMBER), ComfortColumn("Phase", CellFormat.TEXT, primary = true)),
    )

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.widgets(): ResourceListViewModel {
        val viewModel = harness.viewModel(widget, computation = dispatcher)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    private fun describe(catalog: ComfortCatalog = ComfortCatalog(listOf(entry), revision = 1)) {
        harness.descriptors.kept[widget] = setOf(ObjectPath.of("spec", "size"), ObjectPath.of("status", "phase"))
        harness.descriptors.reader = { _, content ->
            val size = (content.at("spec", "size") as? FieldNode.Numeric)?.literal
            val phase = (content.at("status", "phase") as? FieldNode.Text)?.value
            if (size == "-1") ComfortReading(overBudget = true) else ComfortReading(cells = listOf(size.orEmpty(), phase.orEmpty()))
        }
        harness.descriptors.publish(catalog)
    }

    private fun rows(vararg sizes: Int) = ListState.Ready(
        Fixtures.widgetTable(
            *sizes.mapIndexed { index, size ->
                Fixtures.widgetRow("w$index", size = size, phase = "P$index")
            }.toTypedArray(),
        ),
    )

    @Test
    fun descriptorColumnsFollowTheServersAndTheirPrimaryTakesLineOne() = runTest(dispatcher) {
        describe()
        val viewModel = widgets()
        harness.table(widget).value = rows(3)

        val state = viewModel.state.value
        assertEquals(listOf("Name", "Ready", "Age", "Size", "Phase"), state.columns.map { it.name })
        assertEquals(listOf(false, false, false, true, true), state.columns.map { it.descriptor })
        assertEquals("descriptor:Size", state.columns[3].key)
        assertEquals("P0", state.rows.single().primary)
        assertEquals(KindComfort.Applied(entry), state.comfort)
    }

    /** Numbers sort as numbers: 9 before 10, which text would put after it. */
    @Test
    fun aDescriptorNumberColumnSortsAsNumbers() = runTest(dispatcher) {
        describe()
        val viewModel = widgets()
        harness.table(widget).value = rows(10, 9, 100, 1)

        viewModel.onIntent(ListIntent.SortBy(SortKey.Column("descriptor:Size")))

        assertEquals(listOf("1", "9", "10", "100"), viewModel.state.value.rows.map { it.cells[3] })
    }

    @Test
    fun aSavedSortByAColumnThatIsGoneSortsByNameAndSaysSoOnce() = runTest(dispatcher) {
        val lost = ListPrefs(sort = SortOrder(SortKey.Column("descriptor:Replicas"), descending = true))
        harness.store.prefsOf(harness.cluster, widget).value = lost
        val viewModel = widgets()
        harness.table(widget).value = rows(2, 1)
        // Before the catalog loaded the column may still come: no notice yet.
        assertNull(viewModel.state.value.message)

        describe()
        assertEquals(ListMessage.SortLost("Replicas"), viewModel.state.value.message)
        assertEquals(SortOrder(), viewModel.state.value.sort)
        assertEquals(listOf("w0", "w1"), viewModel.state.value.rows.map { it.ref.name })
        assertEquals(lost, harness.store.prefsOf(harness.cluster, widget).value, "the saved sort stays for the descriptor's return")

        viewModel.onIntent(ListIntent.DismissMessage)
        harness.table(widget).value = rows(2, 1, 3)
        assertNull(viewModel.state.value.message)
    }

    /** A2 re-review, item 4: a list that syncs again or loses its server keeps the name order and the note. */
    @Test
    fun aLostSortStaysLostWhileTheListSyncsOrIsUnreachable() = runTest(dispatcher) {
        harness.store.prefsOf(harness.cluster, widget).value = ListPrefs(sort = SortOrder(SortKey.Column("descriptor:Replicas")))
        describe()
        val viewModel = widgets()
        val ready = rows(2, 1)
        harness.table(widget).value = ready
        assertEquals(ListMessage.SortLost("Replicas"), viewModel.state.value.message)

        val unreachable = ListState.Unreachable(ready.table, Instant.fromEpochSeconds(0), KubeFailure.Timeout)
        for (state in listOf(ListState.Syncing(ready.table), unreachable)) {
            harness.table(widget).value = state
            assertEquals(SortOrder(), viewModel.state.value.sort, "$state")
            assertEquals("Replicas", viewModel.state.value.lostSort, "$state")
            assertEquals(ListMessage.SortLost("Replicas"), viewModel.state.value.message, "$state")
        }
    }

    @Test
    fun aBrokenDescriptorLeavesTheGenericListAndNamesItself() = runTest(dispatcher) {
        val broken = BrokenDescriptor(
            DescriptorOrigin.USER,
            "widgets.yaml",
            0,
            "mine",
            widget,
            DescriptorProblem(DescriptorProblem.Code.REQUIRED, "spec.match.group", 3),
        )
        describe(ComfortCatalog(listOf(entry), broken = listOf(broken), revision = 1))
        val viewModel = widgets()
        harness.table(widget).value = rows(3)

        val state = viewModel.state.value
        assertEquals(KindComfort.Broken(broken), state.comfort)
        assertEquals(listOf("Name", "Ready", "Age"), state.columns.map { it.name })
        assertEquals(0, harness.descriptors.readCount)
    }

    @Test
    fun rowsTheDescriptorCouldNotReadAreCounted() = runTest(dispatcher) {
        describe()
        val viewModel = widgets()
        harness.table(widget).value = rows(3, -1, -1)

        val state = viewModel.state.value
        assertEquals(2, state.unread)
        assertEquals(3, state.rows.size, "an unread row stays in the list")
        assertTrue(state.rows.filter { it.ref.name != "w0" }.all { it.cells[3].isEmpty() })
    }

    @Test
    fun aStatusColumnOnLineOneSaysItsNameAndTheRowsHealthIsTheDescriptors() = runTest(dispatcher) {
        harness.descriptors.publish(
            ComfortCatalog(
                listOf(entry.copy(columns = listOf(ComfortColumn("Ready", CellFormat.STATUS, replaces = "Ready", primary = true)))),
                revision = 1,
            ),
        )
        harness.descriptors.reader = { _, _ -> ComfortReading(cells = listOf("False"), health = HealthState.FAILED) }
        val viewModel = widgets()
        harness.table(widget).value = rows(1)

        val state = viewModel.state.value
        val replaced = state.columns.first { !it.descriptor && it.name == "Ready" }
        assertEquals("Ready", replaced.replacedBy)
        assertEquals("Ready", state.columns.last().name, "the column that replaces its namesake keeps the name")
        assertEquals("False", state.rows.single().cells[3])
        // A bare "False" on line one says nothing of what is false (A2 review).
        assertEquals("Ready: False", state.rows.single().primary)
        assertEquals(HealthState.FAILED, state.rows.single().health)
    }

    /** A2 review L6: descriptors that could not be loaded are said once, after the lost sort, and stay away once dismissed. */
    @Test
    fun descriptorsThatDidNotLoadAreSaidOnceAfterALostSort() = runTest(dispatcher) {
        harness.store.prefsOf(harness.cluster, widget).value = ListPrefs(sort = SortOrder(SortKey.Column("descriptor:Size")))
        val viewModel = widgets()
        harness.table(widget).value = rows(2, 1)
        assertNull(viewModel.state.value.message)

        harness.descriptors.loadFailed()
        assertEquals(ListMessage.SortLost("Size"), viewModel.state.value.message)
        viewModel.onIntent(ListIntent.DismissMessage)
        assertEquals(ListMessage.DescriptorsNotLoaded, viewModel.state.value.message)
        viewModel.onIntent(ListIntent.DismissMessage)
        harness.table(widget).value = rows(2, 1, 3)
        assertNull(viewModel.state.value.message)
        assertEquals(listOf("Name", "Ready", "Age"), viewModel.state.value.columns.map { it.name })
    }
}
