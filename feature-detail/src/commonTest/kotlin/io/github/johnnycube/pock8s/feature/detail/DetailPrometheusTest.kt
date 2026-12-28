package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.pod
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.podDetail
import io.github.johnnycube.pock8s.navigation.ClusterSettingsSection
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The Prometheus section of the detail: read only while the overview is on screen, for nodes, pods and workloads; a
 * warning put away for its cause; the way to the cluster's settings.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailPrometheusTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()
    private val reads = MutableStateFlow<PrometheusState>(PrometheusState.Loading)
    private val targets = mutableListOf<UsageTarget>()
    private val dismissed = mutableListOf<PrometheusWarning>()
    private var collecting = 0
    private var dismissOutcome: Outcome<Unit> = Outcome.Success(Unit)
    private val notInstalled = PrometheusState.Warning(PrometheusDetection.NotInstalled, dismissible = true)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        harness.prometheus = object : PrometheusFeed {
            override fun observe(cluster: ClusterId, target: UsageTarget): Flow<PrometheusState> {
                targets += target
                return reads.onStart { collecting++ }.onCompletion { collecting-- }
            }

            override suspend fun dismiss(cluster: ClusterId, warning: PrometheusWarning): Outcome<Unit> {
                dismissed += warning
                return dismissOutcome
            }
        }
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open(ref: ObjectRef, cluster: ClusterId = harness.cluster) = harness.viewModel(
        ref,
        dispatcher,
        DetailArgs(cluster, ref, DetailTab.OVERVIEW),
    ).also { viewModel ->
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
    }

    @Test
    fun aPodsOverviewShowsItsChartsAndAnotherTabEndsTheReads() = runTest(dispatcher) {
        val viewModel = open(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(listOf<UsageTarget>(UsageTarget.Pod(pod.namespace!!, pod.name)), targets)
        reads.value = PrometheusState.Hidden
        assertEquals(PrometheusState.Hidden, viewModel.state.value.prometheus)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        assertEquals(0, collecting)
        assertNull(viewModel.state.value.prometheus)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.OVERVIEW))
        assertEquals(1, collecting)
    }

    @Test
    fun onlyTheWarningOnScreenIsPutAwayAndTheMessageSaysWhereItComesBack() = runTest(dispatcher) {
        val viewModel = open(deployment)
        harness.obj(deployment).value = ObjectState.Ready(Fixtures.deploymentDetail(deployment.name, deployment.namespace!!))
        val dismiss = DetailIntent.DismissPrometheusWarning(PrometheusWarning.NOT_INSTALLED)
        viewModel.onIntent(dismiss)
        reads.value = notInstalled.copy(dismissible = false)
        viewModel.onIntent(dismiss)
        reads.value = notInstalled
        viewModel.onIntent(DetailIntent.DismissPrometheusWarning(PrometheusWarning.SEVERAL))
        assertEquals(emptyList(), dismissed)
        viewModel.onIntent(dismiss)
        assertEquals(listOf(PrometheusWarning.NOT_INSTALLED), dismissed)
        assertEquals(DetailMessage.PrometheusWarningHidden, viewModel.state.value.message)
    }

    @Test
    fun aWarningThatCouldNotBePutAwaySaysSo() = runTest(dispatcher) {
        val viewModel = open(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        reads.value = notInstalled
        val failure = KubeFailure.LocalData(saving = true)
        dismissOutcome = Outcome.Failure(failure)
        viewModel.onIntent(DetailIntent.DismissPrometheusWarning(PrometheusWarning.NOT_INSTALLED))
        assertEquals(DetailMessage.PrometheusWarningNotHidden(failure), viewModel.state.value.message)
    }

    @Test
    fun theWayToTheSettingsOpensThemAtTheCharts() = runTest(dispatcher) {
        val viewModel = open(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        viewModel.onIntent(DetailIntent.OpenPrometheusSettings)
        assertEquals(Route.ClusterSettings(harness.cluster, ClusterSettingsSection.METRICS), harness.navigator.drilled.last())
    }

    @Test
    fun aKindWithoutChartsHasNoSection() = runTest(dispatcher) {
        val service = Fixtures.serviceDetail()
        val viewModel = open(service.ref)
        harness.obj(service.ref).value = ObjectState.Ready(service)
        assertNull(viewModel.state.value.prometheus)
        assertEquals(emptyList(), targets)
    }

    /** The demo cluster has no Prometheus: nothing is read for one, and there is no warning and no section that promises charts. */
    @Test
    fun theDemoClusterHasNoSectionAndNoReads() = runTest(dispatcher) {
        reads.value = notInstalled
        val viewModel = open(pod, ClusterId.DEMO)
        harness.sessions.session(ClusterId.DEMO).resources.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(DetailPhase.Ready, viewModel.state.value.phase)
        assertNotNull(viewModel.state.value.overview)
        assertNull(viewModel.state.value.prometheus)
        assertEquals(emptyList(), targets)
    }
}
