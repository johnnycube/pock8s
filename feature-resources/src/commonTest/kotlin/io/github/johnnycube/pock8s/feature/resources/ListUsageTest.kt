package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The usage on the node and pod lists: read only while the list is on screen, matched to rows by name. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListUsageTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = ListHarness()
    private val reads = MutableStateFlow<UsageState>(UsageState.Loading)
    private val targets = mutableListOf<UsageTarget>()
    private var collecting = 0

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        harness.usage = UsageFeed { _, target ->
            targets += target
            reads.onStart { collecting++ }.onCompletion { collecting-- }
        }
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aPodRowShowsItsOwnUsage() = runTest(dispatcher) {
        val viewModel = harness.viewModel(GroupKind.POD, computation = dispatcher)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))
        assertEquals(listOf<UsageTarget>(UsageTarget.Pods("shop")), targets)
        val api = Usage(250_000_000, 512L * 1024 * 1024)
        reads.value = UsageState.Ready(mapOf(UsageKey(GroupKind.POD, "shop", "api-1") to api), harness.time.now())
        val state = viewModel.state.value
        assertEquals(api, state.usageOf(state.rows.single { it.ref.name == "api-1" }.ref))
        assertNull(state.usageOf(state.rows.single { it.ref.name == "web-1" }.ref), "no value is not zero")
    }

    @Test
    fun theNodeListReadsAllNodesAndAnotherKindReadsNothing() = runTest(dispatcher) {
        val nodes = harness.viewModel(GroupKind.NODE, NamespaceScope.ClusterWide, computation = dispatcher)
        backgroundScope.launch(dispatcher) { nodes.state.collect {} }
        val services = harness.viewModel(GroupKind.SERVICE, computation = dispatcher)
        backgroundScope.launch(dispatcher) { services.state.collect {} }
        assertEquals(listOf<UsageTarget>(UsageTarget.Nodes), targets)
        reads.value = UsageState.Unavailable(MetricsUnavailable.NOT_SERVED)
        assertEquals(UsageState.Unavailable(MetricsUnavailable.NOT_SERVED), nodes.state.value.usage)
        assertNull(services.state.value.usage)
    }

    @Test
    fun theFirstTapSortsTheLargestFirstWithoutASecondReadAndTheOrderFollowsTheValues() = runTest(dispatcher) {
        val viewModel = harness.viewModel(GroupKind.POD, computation = dispatcher)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))
        fun read(api: Long, web: Long) {
            val usage = listOf("api-1" to api, "web-1" to web).associate { (pod, cpu) ->
                UsageKey(GroupKind.POD, "shop", pod) to
                    Usage(cpu, 1)
            }
            reads.value = UsageState.Ready(usage, harness.time.now())
        }
        fun names() = viewModel.state.value.rows.map { it.ref.name }
        read(api = 1, web = 2)
        assertEquals(listOf("api-1", "web-1"), names())

        viewModel.onIntent(ListIntent.SortBy(SortKey.Cpu))
        assertEquals(SortOrder(SortKey.Cpu, descending = true), viewModel.state.value.sort)
        assertEquals(listOf("web-1", "api-1"), names())
        assertEquals(1, collecting, "sorting reads nothing twice")
        assertNull(viewModel.state.value.lostSort)

        viewModel.onIntent(ListIntent.HoldOrder(true))
        read(api = 3, web = 2)
        assertEquals(listOf("web-1", "api-1"), names(), "a finger rests on the list")
        viewModel.onIntent(ListIntent.HoldOrder(false))
        assertEquals(listOf("api-1", "web-1"), names())

        viewModel.onIntent(ListIntent.SortBy(SortKey.Cpu))
        assertEquals(listOf("web-1", "api-1"), names())
    }

    @Test
    fun aSavedSortByUsageIsByNameWithoutAWordWhereTheAppReadsNone() = runTest(dispatcher) {
        harness.usage = null
        val viewModel = harness.viewModel(GroupKind.POD, computation = dispatcher)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("web-1"), Fixtures.podRow("api-1")))
        viewModel.onIntent(ListIntent.SortBy(SortKey.Memory))
        assertEquals(SortOrder(), viewModel.state.value.sort)
        assertNull(viewModel.state.value.message)
        assertEquals(listOf("api-1", "web-1"), viewModel.state.value.rows.map { it.ref.name })
    }

    /** The header never names an order the rows do not have; the choice stays and holds once there are values. */
    @Test
    fun withoutValuesAListSortedByUsageIsByNameAndSaysSo() = runTest(dispatcher) {
        val viewModel = harness.viewModel(GroupKind.POD, computation = dispatcher)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("web-1"), Fixtures.podRow("api-1")))
        val web = mapOf(UsageKey(GroupKind.POD, "shop", "web-1") to Usage(1, 1))
        fun names() = viewModel.state.value.rows.map { it.ref.name }
        reads.value = UsageState.Ready(web, harness.time.now())
        viewModel.onIntent(ListIntent.SortBy(SortKey.Cpu))
        assertEquals(listOf("web-1", "api-1"), names())
        reads.value = UsageState.Loading
        assertEquals(SortOrder(SortKey.Cpu, descending = true), viewModel.state.value.sort, "a new read keeps the last values")
        assertEquals(listOf("web-1", "api-1"), names())
        val denied = KubeFailure.Forbidden(AccessQuery("list", "metrics.k8s.io", "pods"), "shop")
        val without = listOf(
            UsageState.Unavailable(MetricsUnavailable.NOT_SERVED),
            UsageState.Forbidden(denied),
            UsageState.Failed(KubeFailure.Timeout),
        )
        for (state in without) {
            reads.value = UsageState.Ready(web, harness.time.now())
            assertEquals(listOf("web-1", "api-1"), names())
            reads.value = state
            assertEquals(SortOrder(), viewModel.state.value.sort, "$state")
            assertEquals(listOf("api-1", "web-1"), names())
        }
        reads.value = UsageState.Ready(web, harness.time.now())
        assertEquals(SortOrder(SortKey.Cpu, descending = true), viewModel.state.value.sort)

        reads.value = UsageState.Unavailable(MetricsUnavailable.NOT_SERVED)
        viewModel.onIntent(ListIntent.SortBy(SortKey.Name))
        assertEquals(SortOrder(SortKey.Name, descending = true), viewModel.state.value.sort, "a tap turns the order shown")
    }

    /** Every state the screen gets, from the first on, while the usage is loaded anew and when it goes away. */
    @Test
    fun aListComingBackKeepsItsOrderAndNoStateNamesASortTheHeaderDoesNotOffer() = runTest(dispatcher) {
        val web = UsageState.Ready(mapOf(UsageKey(GroupKind.POD, "shop", "web-1") to Usage(1, 1)), harness.time.now())
        harness.usage = UsageFeed { _, _ ->
            flow {
                emit(UsageState.Loading)
                delay(1.seconds)
                emitAll(reads)
            }
        }
        reads.value = web
        val viewModel = harness.viewModel(GroupKind.POD, computation = dispatcher)
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("web-1"), Fixtures.podRow("api-1")))
        val first = backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        viewModel.onIntent(ListIntent.SortBy(SortKey.Cpu))
        advanceTimeBy(2.seconds)
        assertEquals(SortOrder(SortKey.Cpu, descending = true), viewModel.state.value.sort)
        first.cancel()
        advanceTimeBy(6.seconds)

        val shown = mutableListOf<ResourceListState>()
        backgroundScope.launch(dispatcher) { viewModel.state.collect { shown += it } }
        advanceTimeBy(2.seconds)
        assertEquals(listOf(SortOrder(SortKey.Cpu, descending = true)), shown.map { it.sort }.distinct())
        assertEquals(listOf(listOf("web-1", "api-1")), shown.map { state -> state.rows.map { it.ref.name } }.distinct())
        assertTrue(shown.all { it.usage is UsageState.Ready }, "the headers stay tappable")

        for (state in listOf(UsageState.Unavailable(MetricsUnavailable.NOT_SERVED), web, UsageState.Failed(KubeFailure.Timeout))) {
            reads.value = state
        }
        assertEquals(SortOrder(), viewModel.state.value.sort)
        assertTrue(shown.none { SortKey.isUsage(it.sort.key) && it.usage !is UsageState.Ready }, "an arrow on a header that does not sort")
    }

    @Test
    fun aListNoLongerOnScreenStopsReading() = runTest(dispatcher) {
        val viewModel = harness.viewModel(GroupKind.POD, computation = dispatcher)
        val screen = backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        assertEquals(1, collecting)
        screen.cancel()
        advanceTimeBy(6.seconds)
        assertEquals(0, collecting, "nothing is read in the background")
    }
}
