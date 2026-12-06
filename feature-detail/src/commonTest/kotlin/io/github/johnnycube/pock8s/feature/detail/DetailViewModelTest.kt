package io.github.johnnycube.pock8s.feature.detail

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deploymentDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.pod
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.podDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.replicaSet
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.replicaSetDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.secret
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.widget
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.detailOf(
        ref: ObjectRef,
        access: DetailAccess = DetailAccess.Unknown,
        savedState: SavedStateHandle = SavedStateHandle(),
        tab: DetailTab = DetailTab.OVERVIEW,
    ): DetailViewModel {
        val viewModel = harness.viewModel(ref, dispatcher, DetailArgs(harness.cluster, ref, tab), access, savedState)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    /** Acceptance M3-5, part one: a Deployment shows metadata, conditions with reasons, health and its spec. */
    @Test
    fun deploymentShowsOverviewWithConditionsAndSpec() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        assertEquals(DetailPhase.Loading, viewModel.state.value.phase)

        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)

        val state = viewModel.state.value
        val overview = assertNotNull(state.overview)
        assertEquals(DetailPhase.Ready, state.phase)
        assertEquals(listOf(DetailTab.OVERVIEW, DetailTab.EVENTS, DetailTab.YAML), state.tabs, "Containers are for Pods only")
        assertEquals(HealthState.HEALTHY, overview.health)
        assertEquals(listOf("app" to "api", "team" to "shop"), overview.labels)
        assertEquals(listOf("Available", "Progressing"), overview.conditions.map { it.type })
        assertEquals("MinimumReplicasAvailable", overview.conditions.first().reason)
        assertTrue(overview.conditions.all { it.health == HealthState.HEALTHY })
        assertEquals(TreeValue.Scalar("3", ScalarKind.NUMBER), overview.spec.single { it.id == "replicas" }.value)
        assertEquals(TreeValue.Branch(1, list = true), overview.spec.single { it.id == "selector.matchExpressions" }.value)
        assertEquals("selector.matchExpressions.[0].values.[0]", overview.spec.last().id)
        assertEquals(listOf("readyReplicas"), overview.status.map { it.key })
        assertTrue(overview.other.none { it.key == "metadata" }, "metadata is shown as metadata, not as a field tree")
        assertEquals(DrillWord.PODS, state.actions.drill)
        assertEquals(listOf(WriteVerb.RESTART, WriteVerb.SCALE, WriteVerb.EDIT, WriteVerb.DELETE), state.actions.writes.map { it.verb })
    }

    /** Acceptance M3-5, part two: an unknown CRD renders through the same generic model, and drills by its scale selector. */
    @Test
    fun unknownCrdRendersGenerically() = runTest(dispatcher) {
        val viewModel = detailOf(widget)
        harness.obj(widget).value = ObjectState.Ready(Fixtures.widgetDetail())

        val state = viewModel.state.value
        val overview = assertNotNull(state.overview)
        assertEquals(listOf(DetailTab.OVERVIEW, DetailTab.EVENTS, DetailTab.YAML), state.tabs)
        assertEquals(listOf(TreeLine("size", 0, "size", TreeValue.Scalar("2", ScalarKind.NUMBER))), overview.spec)
        assertEquals(HealthState.UNKNOWN, overview.health, "no health rule for an unknown kind without conditions")
        assertEquals(DrillWord.PODS, state.actions.drill, "a scale subresource makes an unknown CRD drill to its pods")
        assertEquals(listOf(WriteVerb.SCALE, WriteVerb.EDIT, WriteVerb.DELETE), state.actions.writes.map { it.verb })
    }

    @Test
    fun secretValuesAreHiddenEverywhere() = runTest(dispatcher) {
        harness.session.resources.yamls[secret] = Outcome.Success("data:\n  password: '***'\n")
        val viewModel = detailOf(secret)
        harness.obj(secret).value = ObjectState.Ready(Fixtures.secretDetail())

        val overview = assertNotNull(viewModel.state.value.overview)
        val data = overview.other.filter { it.id.startsWith("data.") || it.id.startsWith("stringData.") }
        assertEquals(listOf("data.password", "stringData.user"), data.map { it.id })
        assertTrue(data.all { it.value is TreeValue.Hidden })
        assertEquals(SecretMasking.MASK, overview.annotations.toMap()[SecretMasking.LAST_APPLIED])
        val shown = overview.other.mapNotNull { (it.value as? TreeValue.Scalar)?.text } + overview.annotations.map { it.second }
        assertTrue(shown.none { "aHVudGVyMg==" in it || "admin" in it }, "no secret value reaches the screen: $shown")

        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        assertEquals(setOf("data", "stringData"), harness.session.resources.yamlMasking.single().maskedFields)
    }

    @Test
    fun ownerChainIsResolvedUpwardsToTheRoot() = runTest(dispatcher) {
        harness.obj(replicaSet).value = ObjectState.Ready(replicaSetDetail)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)
        val viewModel = detailOf(pod)

        harness.obj(pod).value = ObjectState.Ready(podDetail)

        assertEquals(listOf(deployment, replicaSet), viewModel.state.value.overview?.owners)
        viewModel.onIntent(DetailIntent.OpenOwner(deployment))
        assertEquals(Route.Detail(harness.cluster, deployment), harness.navigator.drilled.single())
    }

    @Test
    fun anOwnerThatNeverAnswersEndsTheChainWithoutBlockingTheScreen() = runTest(dispatcher) {
        val viewModel = detailOf(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)

        assertEquals(listOf(replicaSet), viewModel.state.value.overview?.owners, "the direct owner shows at once")
        advanceTimeBy(10.seconds)
        assertEquals(listOf(replicaSet), viewModel.state.value.overview?.owners)
        assertEquals(DetailPhase.Ready, viewModel.state.value.phase)
    }

    @Test
    fun podContainersCarryHealthRestartsAndPorts() = runTest(dispatcher) {
        val viewModel = detailOf(pod, tab = DetailTab.CONTAINERS)
        harness.obj(pod).value = ObjectState.Ready(podDetail)

        val state = viewModel.state.value
        assertEquals(DetailTab.entries, state.tabs)
        assertEquals(DetailTab.CONTAINERS, state.tab)
        val containers = state.containers.associateBy { it.name }
        assertEquals(listOf("migrate", "api", "sidecar"), state.containers.map { it.name }, "init containers first")
        assertEquals(ContainerKind.INIT, containers.getValue("migrate").kind)
        assertEquals(HealthState.HEALTHY to "Completed", containers.getValue("migrate").let { it.health to it.reason })
        assertEquals(HealthState.FAILED to "CrashLoopBackOff", containers.getValue("api").let { it.health to it.reason })
        assertEquals(7, containers.getValue("api").restarts)
        assertEquals(listOf("http 8080/TCP"), containers.getValue("api").ports)
        assertEquals(HealthState.HEALTHY, containers.getValue("sidecar").health)
        assertTrue(containers.getValue("sidecar").ready)
    }

    @Test
    fun eventsLoadWhenTheirTabOpensAndAreGrouped() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)
        val stream = harness.session.events.stream(NamespaceScope.Named("shop"), deployment)
        stream.value = EventsState.Ready(
            listOf(
                Fixtures.event("ScalingReplicaSet", deployment, count = 2, lastSeen = Fixtures.Now),
                Fixtures.event("ScalingReplicaSet", deployment, count = 1, lastSeen = Fixtures.Now - 5.minutes),
                Fixtures.event("FailedCreate", deployment, EventType.WARNING, lastSeen = Fixtures.Now - 1.minutes),
            ),
        )
        assertEquals(EventsTabState.Loading, viewModel.state.value.events, "no watch before the tab opens")

        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.EVENTS))

        val events = assertIs<EventsTabState.Ready>(viewModel.state.value.events)
        assertEquals(listOf("ScalingReplicaSet" to 3, "FailedCreate" to 1), events.groups.map { it.reason to it.count })
        assertEquals(EventType.WARNING, events.groups.last().type)
    }

    @Test
    fun yamlIsHighlightedWhenItsTabOpensAndCanBeReloaded() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        assertEquals(YamlTabState.NotLoaded, viewModel.state.value.yaml)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        assertIs<YamlTabState.Failed>(viewModel.state.value.yaml)

        harness.session.resources.yamls[deployment] = Outcome.Success(YamlSamples.deployment)
        viewModel.onIntent(DetailIntent.ReloadYaml)

        val yaml = assertIs<YamlTabState.Ready>(viewModel.state.value.yaml)
        assertEquals(YamlSamples.deployment.lines().size, yaml.document.lineCount)
        assertEquals(YamlSamples.deployment, yaml.text)
    }

    @Test
    fun theTabSurvivesProcessDeath() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        detailOf(deployment, savedState = saved).onIntent(DetailIntent.SelectTab(DetailTab.EVENTS))

        val recreated = detailOf(deployment, savedState = saved)

        assertEquals(DetailTab.EVENTS, recreated.state.value.tab)
        assertEquals(EventsTabState.Loading, recreated.state.value.events)
    }

    @Test
    fun deletedAndUnreachableKeepTheLastKnownState() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)

        harness.obj(deployment).value = ObjectState.Failed(KubeFailure.Unreachable("connection refused"))
        val unreachable = viewModel.state.value
        assertIs<DetailPhase.Unreachable>(unreachable.phase)
        assertEquals(HealthState.HEALTHY, unreachable.overview?.health)

        harness.obj(deployment).value = ObjectState.Deleted(null)
        assertEquals(DetailPhase.Deleted, viewModel.state.value.phase)
        assertNotNull(viewModel.state.value.overview, "the last known state stays on screen")
    }

    @Test
    fun forbiddenAndMissingObjectsSayWhatHappened() = runTest(dispatcher) {
        val viewModel = detailOf(secret)
        val denied = KubeFailure.Forbidden(AccessQuery("get", "", "secrets"), "shop")
        harness.obj(secret).value = ObjectState.Forbidden(denied)
        assertEquals(DetailPhase.Forbidden(denied), viewModel.state.value.phase)
        assertNull(viewModel.state.value.overview)

        harness.obj(secret).value = ObjectState.Deleted(null)
        assertEquals(DetailPhase.Deleted, viewModel.state.value.phase)
        assertNull(viewModel.state.value.overview)
    }

    @Test
    fun drillingAPodOpensItsContainersTabInPlace() = runTest(dispatcher) {
        val viewModel = detailOf(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(DrillWord.CONTAINERS, viewModel.state.value.actions.drill)

        viewModel.onIntent(DetailIntent.Drill)

        assertEquals(DetailTab.CONTAINERS, viewModel.state.value.tab)
        assertTrue(harness.navigator.drilled.isEmpty(), "the same object is not stacked again")
    }

    @Test
    fun drillingADeploymentListsItsPods() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)

        viewModel.onIntent(DetailIntent.Drill)

        val route = assertIs<Route.ResourceList>(harness.navigator.drilled.single())
        assertEquals(GroupKind.POD, route.kind)
        assertEquals(NamespaceScope.Named("shop"), route.scope)
    }

    @Test
    fun writeActionsStayDisabledAndNameTheMissingPermission() = runTest(dispatcher) {
        val access = DetailAccess { namespace, query ->
            if (query.verb == "delete") AccessAnswer.Denied(MissingPermission(query, namespace)) else AccessAnswer.Allowed
        }
        val viewModel = detailOf(deployment, access = access)

        val writes = viewModel.state.value.actions.writes.associateBy { it.verb }
        assertNull(writes.getValue(WriteVerb.EDIT).missingPermission)
        assertEquals("needs delete on deployments.apps in namespace shop", writes.getValue(WriteVerb.DELETE).missingPermission)
        assertEquals("kubectl auth can-i delete deployments.apps -n shop", writes.getValue(WriteVerb.DELETE).kubectl)
    }

    /** Spec, "Lists and drill-down": pod leads to containers, container leads to logs; workloads have logs too. */
    @Test
    fun logsOpenForAContainerAPodAndAWorkloadOneLevelDeeper() = runTest(dispatcher) {
        val podView = detailOf(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(LogsActionModel(), podView.state.value.actions.logs)
        podView.onIntent(DetailIntent.OpenLogs(container = "api"))
        podView.onIntent(DetailIntent.OpenLogs())
        val deploymentView = detailOf(deployment)
        deploymentView.onIntent(DetailIntent.OpenLogs())

        assertEquals(
            listOf<Route>(
                Route.Logs(harness.cluster, LogTarget.Container(pod, "api")),
                Route.Logs(harness.cluster, LogTarget.Pod(pod)),
                Route.Logs(harness.cluster, LogTarget.Workload(deployment)),
            ),
            harness.navigator.drilled,
        )
        assertNull(detailOf(secret).state.value.actions.logs, "a Secret has no log")
    }

    @Test
    fun deniedLogsStayVisibleWithTheMissingPermission() = runTest(dispatcher) {
        val access = DetailAccess { namespace, query ->
            if (query == LogFailure.LOG_ACCESS) AccessAnswer.Denied(MissingPermission(query, namespace)) else AccessAnswer.Allowed
        }
        val viewModel = detailOf(pod, access = access)

        val logs = assertNotNull(viewModel.state.value.actions.logs)
        assertFalse(logs.enabled)
        assertEquals("needs get on pods/log in namespace shop", logs.missingPermission)
        assertEquals("kubectl auth can-i get pods --subresource=log -n shop", logs.kubectl)
    }

    @Test
    fun conditionPolarityFollowsTheConditionType() {
        assertEquals(HealthState.WARNING, Conditions.health(ConditionView("MemoryPressure", "True")))
        assertEquals(HealthState.HEALTHY, Conditions.health(ConditionView("MemoryPressure", "False")))
        assertEquals(HealthState.WARNING, Conditions.health(ConditionView("Ready", "False")))
        assertEquals(HealthState.UNKNOWN, Conditions.health(ConditionView("Ready", "Unknown")))
    }

    /** Spec, "Loading and waiting": the bar runs for the object's load, a reconnect and the open tab's own load. */
    @Test
    fun activityFollowsTheObjectAndTheOpenTab() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        assertEquals(DetailActivity.LOADING, viewModel.state.value.activity)

        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)
        assertNull(viewModel.state.value.activity, "a running watch shows no activity")

        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.EVENTS))
        assertEquals(DetailActivity.LOADING_EVENTS, viewModel.state.value.activity)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.OVERVIEW))
        assertNull(viewModel.state.value.activity, "the events load is the Events tab's, not the overview's")

        harness.obj(deployment).value = ObjectState.Unreachable(deploymentDetail, harness.time.now(), KubeFailure.Unreachable("no route"))
        assertEquals(DetailActivity.RECONNECTING, viewModel.state.value.activity)
        harness.obj(deployment).value = ObjectState.Unreachable(deploymentDetail, harness.time.now(), KubeFailure.Timeout, reconnecting = false)
        assertNull(viewModel.state.value.activity, "a watch that gave up waits for Retry")
    }

    /** The owner's report after v0.1.0: a cluster screen that needs a login opens it, once. */
    @Test
    fun aLoginRequiredOpensTheLoginOnceAndOffersItAfterBack() = runTest(dispatcher) {
        harness.navigator.navigate(Route.Detail(harness.cluster, deployment))
        val viewModel = detailOf(deployment)
        val failure = KubeFailure.LoginRequired(IdentityId("i1"))
        harness.obj(deployment).value = ObjectState.Failed(failure)
        assertEquals(listOf<Route>(Route.ClusterLogin(harness.cluster)), harness.navigator.drilled)

        harness.navigator.back()
        viewModel.onIntent(DetailIntent.Retry)
        assertEquals(1, harness.navigator.drilled.size, "backing out of the login does not bounce into it again")
        assertEquals(DetailPhase.Failed(failure), viewModel.state.value.phase)

        viewModel.onIntent(DetailIntent.Resolve)
        assertEquals(List<Route>(2) { Route.ClusterLogin(harness.cluster) }, harness.navigator.drilled)
    }

    @Test
    fun aBlockedLocalNetworkAsksInPlaceInsteadOfOpeningAScreen() = runTest(dispatcher) {
        harness.navigator.navigate(Route.Detail(harness.cluster, deployment))
        val viewModel = detailOf(deployment)
        val failure = KubeFailure.LocalNetworkDenied(ServerOrigin(ServerScheme.HTTPS, "10.0.2.2", 6550), LocalNetworkPermission.DENIED)
        harness.localNetwork.permission = LocalNetworkPermission.DENIED
        harness.obj(deployment).value = ObjectState.Failed(failure)
        assertTrue(harness.navigator.drilled.isEmpty())

        viewModel.onIntent(DetailIntent.Resolve)

        assertEquals(1, harness.localNetwork.requests)
        assertTrue(harness.navigator.drilled.isEmpty())
    }
}
