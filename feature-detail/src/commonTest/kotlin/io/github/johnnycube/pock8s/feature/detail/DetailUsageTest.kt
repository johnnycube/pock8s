package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.pod
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.podDetail
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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

/**
 * The usage section of the detail (M7-3): read only while the overview is on screen, for nodes, pods and workloads, with
 * what the object may use from its own fields.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailUsageTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()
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

    private fun TestScope.open(ref: ObjectRef) = harness.viewModel(
        ref,
        dispatcher,
        DetailArgs(harness.cluster, ref, DetailTab.OVERVIEW),
    ).also { viewModel ->
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
    }

    @Test
    fun aPodsOverviewShowsItsUsageAgainstItsRequests() = runTest(dispatcher) {
        val viewModel = open(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(listOf<UsageTarget>(UsageTarget.Pod(pod.namespace!!, pod.name)), targets)
        assertEquals(UsageState.Loading, viewModel.state.value.usage?.state)
        val ready = UsageState.Ready(mapOf(UsageKey(GroupKind.POD, pod.namespace, pod.name) to Usage(1, 1)), harness.time.now())
        reads.value = ready
        assertEquals(ready, viewModel.state.value.usage?.state)
    }

    @Test
    fun anotherTabEndsTheReadsAndTheOverviewStartsThemAgain() = runTest(dispatcher) {
        val viewModel = open(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(1, collecting)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        assertEquals(0, collecting)
        assertNull(viewModel.state.value.usage)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.OVERVIEW))
        assertEquals(1, collecting)
    }

    @Test
    fun aScreenNoLongerCollectedStopsReadingAfterItsGrace() = runTest(dispatcher) {
        val viewModel = harness.viewModel(pod, dispatcher, DetailArgs(harness.cluster, pod, DetailTab.OVERVIEW))
        val screen = backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(1, collecting)
        screen.cancel()
        advanceTimeBy(6.seconds)
        assertEquals(0, collecting, "nothing is read in the background")
    }

    @Test
    fun aWorkloadReadsThePodsOfItsSelector() = runTest(dispatcher) {
        val viewModel = open(deployment)
        harness.obj(deployment).value = ObjectState.Ready(Fixtures.deploymentDetail(deployment.name, deployment.namespace!!))
        assertEquals(UsageTarget.Workload(deployment, "app=${deployment.name},tier in (web)"), targets.single())
        reads.value = UsageState.Unavailable(MetricsUnavailable.STALE)
        assertEquals(UsageState.Unavailable(MetricsUnavailable.STALE), viewModel.state.value.usage?.state)
    }

    @Test
    fun aKindWithoutUsageHasNoSection() = runTest(dispatcher) {
        val service = Fixtures.serviceDetail()
        val viewModel = open(service.ref)
        harness.obj(service.ref).value = ObjectState.Ready(service)
        assertNull(viewModel.state.value.usage)
        assertEquals(emptyList(), targets)
    }
}
