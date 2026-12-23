package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.pod
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.podDetail
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.metrics.PrometheusFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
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

/**
 * The Prometheus section of the detail (M7-4): read only while the overview is on screen, for nodes, pods and workloads; a
 * choice only among the Services offered; the way to the cluster's settings.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailPrometheusTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()
    private val reads = MutableStateFlow<PrometheusState>(PrometheusState.Loading)
    private val targets = mutableListOf<UsageTarget>()
    private val chosen = mutableListOf<PrometheusSource>()
    private var collecting = 0
    private var chooseOutcome: Outcome<Unit> = Outcome.Success(Unit)
    private val a = PrometheusSource("monitoring", "prometheus-operated", "web")
    private val b = PrometheusSource("monitoring", "kube-prometheus-stack-prometheus", "http-web")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        harness.prometheus = object : PrometheusFeed {
            override fun observe(cluster: ClusterId, target: UsageTarget): Flow<PrometheusState> {
                targets += target
                return reads.onStart { collecting++ }.onCompletion { collecting-- }
            }

            override suspend fun choose(cluster: ClusterId, source: PrometheusSource): Outcome<Unit> {
                chosen += source
                return chooseOutcome
            }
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
    fun aPodsOverviewShowsItsChartsAndAnotherTabEndsTheReads() = runTest(dispatcher) {
        val viewModel = open(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(listOf<UsageTarget>(UsageTarget.Pod(pod.namespace!!, pod.name)), targets)
        reads.value = PrometheusState.Off
        assertEquals(PrometheusState.Off, viewModel.state.value.prometheus)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        assertEquals(0, collecting)
        assertNull(viewModel.state.value.prometheus)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.OVERVIEW))
        assertEquals(1, collecting)
    }

    @Test
    fun onlyAServiceOfferedNowIsChosen() = runTest(dispatcher) {
        val viewModel = open(deployment)
        harness.obj(deployment).value = ObjectState.Ready(Fixtures.deploymentDetail(deployment.name, deployment.namespace!!))
        viewModel.onIntent(DetailIntent.ChoosePrometheus(a))
        assertEquals(emptyList(), chosen, "nothing is offered while it loads")
        reads.value = PrometheusState.Choose(listOf(a, b))
        viewModel.onIntent(DetailIntent.ChoosePrometheus(PrometheusSource("kube-system", "evil", "80")))
        viewModel.onIntent(DetailIntent.ChoosePrometheus(b))
        assertEquals(listOf(b), chosen)
    }

    @Test
    fun aChoiceTheStoreRefusesSaysSo() = runTest(dispatcher) {
        val viewModel = open(deployment)
        harness.obj(deployment).value = ObjectState.Ready(Fixtures.deploymentDetail(deployment.name, deployment.namespace!!))
        reads.value = PrometheusState.Choose(listOf(a))
        val failure = KubeFailure.Unexpected("Prometheus charts are off for this cluster")
        chooseOutcome = Outcome.Failure(failure)
        viewModel.onIntent(DetailIntent.ChoosePrometheus(a))
        assertEquals(listOf(a), chosen)
        assertEquals(DetailMessage.PrometheusNotChosen(failure), viewModel.state.value.message)
    }

    @Test
    fun theOffStateLeadsToTheClustersSettings() = runTest(dispatcher) {
        val viewModel = open(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        viewModel.onIntent(DetailIntent.OpenClusterSettings)
        assertEquals(Route.ClusterSettings(harness.cluster), harness.navigator.drilled.last())
    }

    @Test
    fun aKindWithoutChartsHasNoSection() = runTest(dispatcher) {
        val service = Fixtures.serviceDetail()
        val viewModel = open(service.ref)
        harness.obj(service.ref).value = ObjectState.Ready(service)
        assertNull(viewModel.state.value.prometheus)
        assertEquals(emptyList(), targets)
    }
}
