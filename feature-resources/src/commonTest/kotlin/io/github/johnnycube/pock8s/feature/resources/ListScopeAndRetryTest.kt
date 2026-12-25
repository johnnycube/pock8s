package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.status.HealthInput
import io.github.johnnycube.pock8s.domain.status.HealthRules
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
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
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes

/** The namespace of a row in a list across all namespaces, and the rows of a list whose Retry runs. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListScopeAndRetryTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = ListHarness()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.listOfPods(scope: NamespaceScope): ResourceListViewModel =
        harness.viewModel(scope = scope, computation = dispatcher).also { viewModel ->
            backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        }

    private val twoNamespaces = Fixtures.podTable(
        Fixtures.podRow("web", namespace = "shop"),
        Fixtures.podRow("web", namespace = "billing"),
        Fixtures.podRow("api", namespace = "shop"),
    )

    /** Regression: two pods of one name could not be told apart. */
    @Test
    fun aListAcrossAllNamespacesNamesTheNamespaceOfEachRow() = runTest(dispatcher) {
        val viewModel = listOfPods(NamespaceScope.All)
        harness.table(GroupKind.POD, NamespaceScope.All).value = ListState.Ready(twoNamespaces)

        val rows = viewModel.state.value.rows
        assertEquals(listOf("api" to "shop", "web" to "billing", "web" to "shop"), rows.map { it.ref.name to it.secondary.first() })
        assertEquals("Namespace", viewModel.state.value.columns.first().name)

        viewModel.onIntent(ListIntent.SortBy(viewModel.state.value.columns.first().sortKey))
        assertEquals(listOf("billing/web", "shop/api", "shop/web"), viewModel.state.value.rows.map { "${it.ref.namespace}/${it.ref.name}" })
        assertEquals(null, viewModel.state.value.message)

        viewModel.onIntent(ListIntent.FilterChanged("billing"))
        assertEquals(listOf("web"), viewModel.state.value.rows.map { it.ref.name })
    }

    /** One namespace is in the header; a saved sort by namespace is no lost column there. */
    @Test
    fun aListOfOneNamespaceDoesNotRepeatIt() = runTest(dispatcher) {
        val all = listOfPods(NamespaceScope.All)
        harness.table(GroupKind.POD, NamespaceScope.All).value = ListState.Ready(twoNamespaces)
        all.onIntent(ListIntent.SortBy(all.state.value.columns.first().sortKey))

        val shop = listOfPods(ListHarness.shop)
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("web"), Fixtures.podRow("api")))
        val state = shop.state.value
        assertEquals("Name", state.columns.first().name)
        assertEquals(listOf("api", "web"), state.rows.map { it.ref.name })
        assertEquals(listOf("0 restarts", "5m"), state.rows.first().secondary)
        assertEquals(null, state.message, "no notice of a lost column")
    }

    /** Regression: the nodes opened from the namespace shop said "nodes shop". */
    @Test
    fun aListOfAKindWithoutNamespacesNamesTheClusterFromTheStart() = runTest(dispatcher) {
        val viewModel = harness.viewModel(GroupKind.NODE, ListHarness.shop, computation = dispatcher)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        assertEquals(NamespaceScope.ClusterWide, viewModel.state.value.scope, "before the first rows")

        val listed = ListState.Ready(Fixtures.podTable(Fixtures.podRow("node-1")).copy(type = Fixtures.nodes))
        val tables = listOf(ListHarness.shop, NamespaceScope.ClusterWide).map { harness.table(GroupKind.NODE, it) }
        tables.forEach { it.value = listed }
        assertEquals(1, viewModel.state.value.totalRows)
        assertEquals(NamespaceScope.ClusterWide, viewModel.state.value.scope)

        tables.forEach { it.value = ListState.Failed(KubeFailure.Timeout) }
        assertEquals(NamespaceScope.ClusterWide, viewModel.state.value.scope, "after a failure")
    }

    /** Retry collects the list anew, and the last known rows and their age outlast it. */
    @Test
    fun aRetryKeepsTheLastRowsAndTheTimeTheClusterWasLost() = runTest(dispatcher) {
        val viewModel = listOfPods(ListHarness.shop)
        val table = harness.table(GroupKind.POD)
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
        table.value = ListState.Failed(KubeFailure.Unreachable("no route"))
        val lost = assertIs<ListPhase.Unreachable>(viewModel.state.value.phase).since

        harness.time.advanceBy(5.minutes)
        table.value = ListState.Syncing()
        viewModel.onIntent(ListIntent.Retry)
        assertEquals(listOf("api-1"), viewModel.state.value.rows.map { it.ref.name }, "while the retry runs")

        table.value = ListState.Failed(KubeFailure.Unreachable("no route"))
        assertEquals(listOf("api-1"), viewModel.state.value.rows.map { it.ref.name }, "after it failed")
        assertEquals(lost, assertIs<ListPhase.Unreachable>(viewModel.state.value.phase).since)
    }

    /** A ConfigMap has no health, so its row claims none; a pod whose state could not be read stays Unknown. */
    @Test
    fun onlyAKindWithHealthShowsOne() = runTest(dispatcher) {
        val kind = ListHarness.configMaps.groupKind
        val judged = HealthRules.evaluate(HealthInput(kind))
        val pod = HealthRules.evaluate(HealthInput(GroupKind.POD))
        val row = Fixtures.podRow("a").copy(health = judged)
        val rows = RowModels.build(Fixtures.podTable(), listOf(row, Fixtures.podRow("b").copy(health = pod)))
        assertEquals(listOf(null, HealthState.UNKNOWN), rows.map { it.health })
    }

    /** An object nobody reconciles yet, in a list whose other objects say Ready: its health is not known, not absent. */
    @Test
    fun anObjectWithoutHealthAmongOthersWithHealthIsUnknown() = runTest(dispatcher) {
        val viewModel = listOfPods(ListHarness.shop)
        val table = harness.table(GroupKind.POD)
        val new = Fixtures.podRow("new").copy(health = HealthVerdict.None)
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("ready"), new))
        viewModel.onIntent(ListIntent.SortBy(SortKey.Health))
        assertEquals(
            listOf("new" to HealthState.UNKNOWN, "ready" to HealthState.HEALTHY),
            viewModel.state.value.rows.map { it.ref.name to it.health },
            "Unknown, and before the healthy ones",
        )

        // Any object says Terminating while it is deleted, a ConfigMap too: that is no sign that its kind has health.
        val terminating = HealthRules.evaluate(HealthInput(ListHarness.configMaps.groupKind, deleting = true))
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("gone").copy(health = terminating), new))
        assertEquals(
            mapOf("gone" to HealthState.PROGRESSING, "new" to null),
            viewModel.state.value.rows.associate { it.ref.name to it.health },
        )

        // Suspended is read from the spec alone, as a ScheduledBackup of CloudNativePG says it, which has no conditions.
        val suspended = HealthRules.evaluate(HealthInput(ListHarness.configMaps.groupKind, suspended = true))
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("paused").copy(health = suspended), new))
        assertEquals(
            mapOf("paused" to HealthState.SUSPENDED, "new" to null),
            viewModel.state.value.rows.associate { it.ref.name to it.health },
        )
    }
}
