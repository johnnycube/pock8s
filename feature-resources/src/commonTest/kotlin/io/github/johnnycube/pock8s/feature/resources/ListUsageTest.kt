package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlin.time.Duration.Companion.seconds

/** The usage on the node and pod lists (M7-3): read only while the list is on screen, matched to rows by name. */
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
    fun aListNoLongerOnScreenStopsReading() = runTest(dispatcher) {
        val viewModel = harness.viewModel(GroupKind.POD, computation = dispatcher)
        val screen = backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        assertEquals(1, collecting)
        screen.cancel()
        advanceTimeBy(6.seconds)
        assertEquals(0, collecting, "nothing is read in the background")
    }
}
