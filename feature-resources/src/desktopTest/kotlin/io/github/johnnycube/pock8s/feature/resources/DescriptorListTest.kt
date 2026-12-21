package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The list with a descriptor (backlog M6-2): its columns, its badge, and the generic list under a descriptor not used. */
@OptIn(ExperimentalTestApi::class)
class DescriptorListTest {
    private val harness = ListHarness()
    private val widget = Fixtures.widgets.groupKind

    /** The widget descriptor of the fixtures, as the runtime reads a kept row: phase and size. */
    private fun useWidgetDescriptor(threads: MutableList<String>? = null) {
        harness.descriptors.kept[widget] = setOf(ObjectPath.of("spec", "size"), ObjectPath.of("status", "phase"))
        harness.descriptors.reader = { _, content ->
            threads?.add(Thread.currentThread().name)
            val phase = (content.at("status", "phase") as? FieldNode.Text)?.value.orEmpty()
            val size = (content.at("spec", "size") as? FieldNode.Numeric)?.literal.orEmpty()
            ComfortReading(
                cells = listOf(
                    if (phase ==
                        "Running"
                    ) {
                        "True"
                    } else {
                        "False"
                    },
                    size,
                    "",
                ),
                health = if (phase == "Running") HealthState.HEALTHY else HealthState.FAILED,
            )
        }
        harness.descriptors.publish(ComfortCatalog(listOf(ListFixtures.widgetEntry), revision = 1))
    }

    private fun widgets(count: Int) = ListState.Ready(
        Fixtures.widgetTable(
            *(1..count).map {
                Fixtures.widgetRow("w-${it.toString().padStart(4, '0')}", size = count - it)
            }.toTypedArray(),
        ),
    )

    /** Backlog M6-2's acceptance test, "Generic fallback on broken descriptor": the generic list, under the banner row. */
    @Test
    fun genericFallbackOnBrokenDescriptor() = uiTest(expandedLight) {
        useWidgetDescriptor()
        harness.descriptors.publish(
            ComfortCatalog(listOf(ListFixtures.widgetEntry), broken = listOf(ListFixtures.brokenWidget.descriptor), revision = 2),
        )
        harness.table(widget).value = ListState.Ready(Fixtures.widgetTable(*ListFixtures.genericWidgets()))
        val viewModel = harness.viewModel(
            widget,
            computation = Dispatchers.Default,
            viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        setContent { Themed(expandedLight) { ResourceListRoute(viewModel) } }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("green", substring = true)).fetchSemanticsNodes().isNotEmpty() }

        onNodeWithTag(DESCRIPTOR_BANNER_TAG).assertIsDisplayed()
        onNodeWithText("Descriptor not used, broken:", substring = true).assertIsDisplayed()
        onNodeWithText("The generic view is shown.").assertIsDisplayed()
        // The rows are the server's alone: its columns, nothing of the descriptor, nothing read.
        assertEquals(Fixtures.widgetColumns.map { it.name }, viewModel.state.value.columns.map { it.name })
        assertTrue(viewModel.state.value.columns.none { it.descriptor || it.replacedBy != null })
        assertEquals(0, harness.descriptors.readCount)
        assertEquals(KindComfort.Broken(ListFixtures.brokenWidget.descriptor), viewModel.state.value.comfort)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun theBadgeNamesTheDescriptorAndItsColumnsSortAsNumbers() = uiTest(expandedLight) {
        useWidgetDescriptor()
        harness.table(widget).value = widgets(12)
        val viewModel = harness.viewModel(
            widget,
            computation = Dispatchers.Default,
            viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        setContent { Themed(expandedLight) { ResourceListRoute(viewModel) } }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("w-0001", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag(DESCRIPTOR_BADGE_TAG).assertIsDisplayed()
        onNodeWithText("widget-pack").assertIsDisplayed()

        onNodeWithText("Size").performClick()
        waitUntil(timeoutMillis = 5_000) { viewModel.state.value.sort.key == SortKey.Column("descriptor:Size") }
        // 0, 1, 2 ... 11 by number, not "0", "1", "10", "11", "2" by text.
        assertEquals((0..11).map { "$it" }, viewModel.state.value.rows.map { it.cells[4] })
        viewModel.viewModelScope.cancel()
    }

    /** 0.5 design, section 3: every reading runs on the list's computation dispatcher, never on the main thread. */
    @Test
    fun readingsRunOnTheComputationDispatcher() = uiTest(compactLight) {
        val threads = Collections.synchronizedList(mutableListOf<String>())
        useWidgetDescriptor(threads)
        harness.table(widget).value = widgets(20)
        val executor = Executors.newSingleThreadExecutor { Thread(it, "list-computation") }
        val viewModel = harness.viewModel(
            widget,
            computation = executor.asCoroutineDispatcher(),
            viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        setContent { Themed(compactLight) { ResourceListRoute(viewModel) } }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("w-0001", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(20, threads.size)
        assertTrue(threads.all { it.startsWith("list-computation") }, "read on $threads")
        viewModel.viewModelScope.cancel()
        executor.shutdown()
    }

    /** A saved sort by a descriptor's column that this list does not have: sorted by name, and said so. */
    @Test
    fun aLostSortFallsBackToTheNameAndSaysSo() = uiTest(compactLight) {
        useWidgetDescriptor()
        harness.store.prefsOf(harness.cluster, widget).value =
            ListPrefs(sort = SortOrder(SortKey.Column("descriptor:Replicas"), descending = true))
        harness.table(widget).value = widgets(5)
        val viewModel = harness.viewModel(
            widget,
            computation = Dispatchers.Default,
            viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        setContent { Themed(compactLight) { ResourceListRoute(viewModel) } }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("w-0001", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag(SORT_LOST_TAG).assertIsDisplayed()
        onNodeWithText("no column Replicas", substring = true).assertIsDisplayed()
        assertEquals(SortOrder(), viewModel.state.value.sort)
        assertEquals((1..5).map { "w-000$it" }, viewModel.state.value.rows.map { it.ref.name })
        // Said once: dismissed, it stays away while the list lives.
        onNodeWithText("Dismiss").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("no column Replicas", substring = true)).fetchSemanticsNodes().isEmpty() }
        assertEquals(null, viewModel.state.value.message)
        viewModel.viewModelScope.cancel()
    }

    /** Rotation keeps a descriptor column's sort and the scroll position (CONTRIBUTING.md, testing rules). */
    @Test
    fun aDescriptorSortAndTheScrollSurviveRecreation() = uiTest(expandedLight) {
        useWidgetDescriptor()
        harness.table(widget).value = widgets(300)
        val viewModel = harness.viewModel(
            widget,
            computation = Dispatchers.Default,
            viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        val restoration = RecreationTester(this)
        restoration.setContent { Themed(expandedLight) { ResourceListRoute(viewModel) } }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("w-0001", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Size").performClick()
        waitUntil(timeoutMillis = 5_000) { viewModel.state.value.rows.firstOrNull()?.ref?.name == "w-0300" }
        onNodeWithTag(LIST_TAG).performScrollToIndex(150)
        val shown = viewModel.state.value.rows[152].key

        restoration.recreate()

        onNodeWithTag(rowTag(shown)).assertIsDisplayed()
        assertTrue(onAllNodes(hasText("w-0300", substring = true)).fetchSemanticsNodes().isEmpty(), "the list is still scrolled")
        assertEquals(SortOrder(SortKey.Column("descriptor:Size")), viewModel.state.value.sort)
        assertEquals(SortOrder(SortKey.Column("descriptor:Size")), harness.store.prefsOf(harness.cluster, widget).value.sort)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun descriptorColumns() = ScreenshotMatrix.capture("list-descriptor-columns") {
        ListFixtures.Screen(ListFixtures.described(), withPane = false)
    }

    @Test
    fun brokenDescriptorRow() = ScreenshotMatrix.capture("list-descriptor-broken") {
        ListFixtures.Screen(ListFixtures.described(ListFixtures.brokenWidget), withPane = false)
    }

    @Test
    fun mismatchedDescriptorRow() = ScreenshotMatrix.capture("list-descriptor-mismatch") {
        ListFixtures.Screen(ListFixtures.described(ListFixtures.mismatchedWidget), withPane = false)
    }

    /** The user's descriptor that replaces the built-in one, with rows it could not read counted at the end. */
    @Test
    fun userDescriptorBadge() = ScreenshotMatrix.capture("list-descriptor-user") {
        val mine = ListFixtures.widgetEntry.copy(
            name = "my-widgets",
            origin = DescriptorOrigin.USER,
            source = "widgets.yaml",
            replacesBuiltIn = "widget-pack",
        )
        ListFixtures.Screen(ListFixtures.described(KindComfort.Applied(mine), unread = 2), withPane = false)
    }
}
