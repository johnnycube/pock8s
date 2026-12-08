package io.github.johnnycube.pock8s.feature.detail

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldNode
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
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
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
        access: DetailAccess? = null,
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
        assertNull(denied.query.asKubectl("shop", denied.subject), "the server has not said who the credential is: no command")

        // The command next to a 403 is for the cluster admin, so it asks for the subject the read was denied to.
        harness.session.access.subject = Fixtures.ada
        harness.obj(secret).value = ObjectState.Forbidden(denied.copy(query = AccessQuery("get", "", "secrets", name = secret.name)))
        val failure = assertIs<DetailPhase.Forbidden>(viewModel.state.value.phase).failure
        assertEquals(
            "kubectl auth can-i get secrets/${secret.name} -n shop --as=ada@example.com --as-group=platform",
            failure.query.asKubectl(failure.namespace, failure.subject),
        )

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
            if (query.verb == "delete") AccessAnswer.Denied(MissingPermission(query, namespace, Fixtures.ada)) else AccessAnswer.Allowed
        }
        val viewModel = detailOf(deployment, access = access)

        val writes = viewModel.state.value.actions.writes.associateBy { it.verb }
        assertNull(writes.getValue(WriteVerb.EDIT).missing)
        // The question names the object, so a grant by `resourceNames` would be seen; the command asks about it too,
        // and for the subject it was denied to.
        val delete = MissingPermission(AccessQuery("delete", "apps", "deployments", name = "api"), "shop", Fixtures.ada)
        assertEquals(delete, writes.getValue(WriteVerb.DELETE).missing)
        assertEquals("kubectl auth can-i delete deployments.apps/api -n shop --as=ada@example.com --as-group=platform", delete.kubectl())
    }

    /**
     * A permission granted by `resourceNames` holds for the named object and no other (seen on k3s v1.37: `can-i delete
     * configmaps` no, `can-i delete configmaps/app-config` yes). The log of a workload is the log of pods nobody knows
     * here: a rule that names pods makes it unknown, so it stays enabled and the server decides.
     */
    @Test
    fun aPermissionGrantedByNameHoldsForThatObjectOnly() = runTest(dispatcher) {
        harness.session.access.rules["shop"] = AccessRules(
            listOf(
                ResourceRule(setOf("get", "patch", "delete"), setOf("apps"), setOf("deployments"), resourceNames = setOf("api")),
                ResourceRule(setOf("get"), setOf(""), setOf("pods/log"), resourceNames = setOf(pod.name)),
            ),
        )
        fun denied(ref: ObjectRef): Set<String> = detailOf(ref).state.value.actions.let { actions ->
            buildSet {
                if (actions.logs?.enabled == false) add("logs")
                actions.writes.filter { it.missing != null }.forEach { add(it.verb.name.lowercase()) }
            }
        }
        assertEquals(setOf("scale"), denied(deployment), "the rule names api; scale is another resource")
        assertEquals(setOf("restart", "scale", "edit", "delete"), denied(deployment.copy(name = "web")), "logs: unknown, so enabled")
        assertEquals(setOf("edit", "delete"), denied(pod), "the log of this pod is granted by name")
        assertEquals(setOf("logs", "edit", "delete"), denied(pod.copy(name = "web-1")))
        assertTrue(harness.session.access.preciseCalls.isEmpty(), "no review without a name is asked: it would say no")
    }

    /** One rule for every copied command (spec, "RBAC-aware UI"): no command when a word of the cluster is not plain. */
    @Test
    fun anObjectWhoseNameOrNamespaceIsNotPlainGetsNoCommandToCopy() = runTest(dispatcher) {
        val hostile = listOf(
            "x;id", "a b $(id) `id`", "q'uote", "-rf", "--server=https:evil.example", "line\nbreak", "ctrl\u0003c", "caf\u00e9",
        )
        fun commands(ref: ObjectRef, subject: AccessSubject? = Fixtures.ada): List<String?> {
            val access = DetailAccess { namespace, query -> AccessAnswer.Denied(MissingPermission(query, namespace, subject)) }
            return detailOf(ref, access = access).state.value.actions.let { actions ->
                (actions.writes.map { it.missing } + actions.logs?.missing).map { assertNotNull(it).kubectl() }
            }
        }
        val asAda = "--as=ada@example.com --as-group=platform"
        assertEquals(
            listOf(
                "kubectl auth can-i patch deployments.apps/api -n shop $asAda",
                "kubectl auth can-i patch deployments.apps/api --subresource=scale -n shop $asAda",
                "kubectl auth can-i patch deployments.apps/api -n shop $asAda",
                "kubectl auth can-i delete deployments.apps/api -n shop $asAda",
                "kubectl auth can-i get pods --subresource=log -n shop $asAda",
            ),
            commands(deployment),
        )
        val none = listOf<String?>(null, null, null, null, null)
        for (word in hostile) {
            // The log of a deployment's pods names no object: its command is the one that stays.
            val logsOnly = listOf(null, null, null, null, "kubectl auth can-i get pods --subresource=log -n shop $asAda")
            assertEquals(logsOnly, commands(deployment.copy(name = word)), word)
            assertEquals(none, commands(deployment.copy(namespace = word)), word)
            assertEquals(listOf<String?>(null, null, null), commands(pod.copy(name = word)), word)
            // The subject and its groups are words of the command too.
            assertEquals(none, commands(deployment, AccessSubject(word, listOf("system:authenticated"))), word)
            assertEquals(none, commands(deployment, Fixtures.ada.copy(groups = Fixtures.ada.groups + word)), word)
        }
        // The command is for an admin and asks for the subject: unknown, there is nobody to ask for.
        assertEquals(none, commands(deployment, subject = null))
    }

    /**
     * A lock that an answer of the cache put on an action must not outlive that answer. The viewer's role shrinks to
     * the narrow one while the detail is open; a 403 on the object's events makes the cache forget the namespace, and
     * the actions are asked again: Logs is now denied with its permission, Scale no longer is.
     */
    @Test
    fun theActionsAreAskedAgainWhenA403AtRuntimeForgetsTheCachedPermissions() = runTest(dispatcher) {
        harness.session.actAs(AccessRoles.namespaceViewer, "shop")
        val viewModel = detailOf(deployment, tab = DetailTab.EVENTS)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)
        fun denied() = viewModel.state.value.actions.let { actions ->
            buildSet {
                if (actions.logs?.enabled == false) add("logs")
                actions.writes.filter { it.missing != null }.forEach { add(it.verb.name.lowercase()) }
            }
        }
        assertEquals(setOf("restart", "scale", "edit", "delete"), denied())

        harness.session.access.rules["shop"] = AccessRoles.narrow.rules
        assertEquals(setOf("restart", "scale", "edit", "delete"), denied(), "the cached answers stand until something says otherwise")
        val listEvents = KubeFailure.Forbidden(AccessQuery("list", "", "events"), "shop")
        harness.session.events.stream(NamespaceScope.Named("shop"), deployment).value = EventsState.Forbidden(listEvents)

        assertEquals(setOf("logs", "restart", "edit", "delete"), denied())
        assertEquals(2, harness.session.access.rulesCalls, "one review per round, however many actions")
    }

    /** The same from the other side: a refresh of My Access, new credentials or a list that proved a denial stale. */
    @Test
    fun theActionsAreAskedAgainWhenTheCacheIsInvalidated() = runTest(dispatcher) {
        harness.session.actAs(AccessRoles.narrow, "shop")
        val viewModel = detailOf(pod)
        assertEquals(false, viewModel.state.value.actions.logs?.enabled)

        harness.session.actAs(AccessRoles.clusterAdmin, "shop")
        harness.session.accessCache.invalidateAll()

        val writes = listOf(WriteActionModel(WriteVerb.EDIT), WriteActionModel(WriteVerb.DELETE))
        assertEquals(DetailActions(DrillWord.CONTAINERS, LogsActionModel(), writes, ShellActionModel()), viewModel.state.value.actions)
    }

    /**
     * Acceptance M4-3, "three test roles render as specified", for the detail of a deployment and of a pod: the answers
     * come from the permission cache of the session, as in the app, and every action stays listed.
     */
    @Test
    fun theThreeRolesGetTheirActionsDisabledWithTheMissingPermission() = runTest(dispatcher) {
        val denied = mapOf(
            AccessRoles.clusterAdmin to emptySet(),
            AccessRoles.namespaceViewer to setOf("restart", "scale", "edit", "delete"),
            // Partial verbs: the role scales (patch on deployments/scale) but may not patch or delete the deployment.
            AccessRoles.narrow to setOf("logs", "restart", "edit", "delete"),
        )
        for ((role, expected) in denied) {
            val harness = DetailHarness().apply { session.actAs(role, "shop") }
            val viewModel = harness.viewModel(deployment, dispatcher)
            backgroundScope.launch(dispatcher) { viewModel.state.collect {} }

            val actions = viewModel.state.value.actions
            assertEquals(listOf(WriteVerb.RESTART, WriteVerb.SCALE, WriteVerb.EDIT, WriteVerb.DELETE), actions.writes.map { it.verb })
            val actual = buildSet {
                if (actions.logs?.enabled == false) add("logs")
                actions.writes.filter { it.missing != null }.forEach { add(it.verb.name.lowercase()) }
            }
            assertEquals(expected, actual, role.name)

            val podView = harness.viewModel(pod, dispatcher)
            backgroundScope.launch(dispatcher) { podView.state.collect {} }
            assertEquals(role != AccessRoles.narrow, podView.state.value.actions.logs?.enabled, "${role.name}: a pod's log")
            assertEquals(1, harness.session.access.rulesCalls, "${role.name}: one rules review answers both screens")
        }
    }

    @Test
    fun theNarrowRoleIsToldWhichPermissionEachActionLacks() = runTest(dispatcher) {
        harness.session.actAs(AccessRoles.narrow, "shop")
        val actions = detailOf(deployment).state.value.actions

        // The pods of the deployment are not known here, so the log is asked for without a name.
        val scaler = AccessRoles.narrow.subject
        val asScaler = "--as=system:serviceaccount:shop:scaler"
        val logs = MissingPermission(AccessQuery("get", "", "pods", "log", anyName = true), "shop", scaler)
        assertEquals(LogsActionModel(logs), actions.logs)
        assertEquals("kubectl auth can-i get pods --subresource=log -n shop $asScaler", logs.kubectl())
        val writes = actions.writes.associateBy { it.verb }
        assertEquals(WriteActionModel(WriteVerb.SCALE), writes.getValue(WriteVerb.SCALE))
        val patch = MissingPermission(AccessQuery("patch", "apps", "deployments", name = "api"), "shop", scaler)
        assertEquals(patch, writes.getValue(WriteVerb.RESTART).missing)
        assertEquals(patch, writes.getValue(WriteVerb.EDIT).missing, "the same permission: the screen names it once")
        assertEquals("kubectl auth can-i patch deployments.apps/api -n shop $asScaler", patch.kubectl())
        assertEquals(AccessQuery("delete", "apps", "deployments", name = "api"), writes.getValue(WriteVerb.DELETE).missing?.query)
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

    /**
     * Backlog M5-3: a pod's Shell opens its only main container, or the Containers tab when there are several; a
     * container's own Shell opens that one. The terminal asks the guard; the detail only navigates.
     */
    @Test
    fun aShellOpensTheOnlyMainContainerOrTheContainersToPickOne() = runTest(dispatcher) {
        val podView = detailOf(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)
        assertEquals(ShellActionModel(), podView.state.value.actions.shell)

        podView.onIntent(DetailIntent.OpenShell())
        assertEquals(DetailTab.CONTAINERS, podView.state.value.tab, "api and sidecar: the user picks")
        assertTrue(harness.navigator.drilled.isEmpty())
        podView.onIntent(DetailIntent.OpenShell("sidecar"))

        val single = ObjectRef(GroupKind.POD, "shop", "single-1")
        val singleView = detailOf(single)
        val content = Fixtures.fields(
            "spec" to Fixtures.fields(
                "initContainers" to FieldNode.Items(listOf(Fixtures.fields("name" to Fixtures.text("migrate")))),
                "containers" to FieldNode.Items(listOf(Fixtures.fields("name" to Fixtures.text("app")))),
            ),
        )
        harness.obj(single).value = ObjectState.Ready(podDetail.copy(ref = single, content = content))
        singleView.onIntent(DetailIntent.OpenShell())

        assertEquals(
            listOf<Route>(Route.Terminal(harness.cluster, pod, "sidecar"), Route.Terminal(harness.cluster, single, "app")),
            harness.navigator.drilled,
        )
        assertNull(detailOf(deployment).state.value.actions.shell, "a deployment has no shell of its own")
    }

    /** A viewer may read the pod but not exec into it: Shell stays, disabled, naming the verb the server asks for. */
    @Test
    fun aDeniedShellStaysVisibleWithTheMissingPermissionAndOpensNothing() = runTest(dispatcher) {
        harness.session.actAs(AccessRoles.namespaceViewer, "shop")
        val podView = detailOf(pod)
        harness.obj(pod).value = ObjectState.Ready(podDetail)

        val shell = assertNotNull(podView.state.value.actions.shell)
        assertFalse(shell.enabled)
        assertEquals(AccessQuery("get", "", "pods", "exec", pod.name), shell.missing?.query)
        podView.onIntent(DetailIntent.OpenShell("api"))
        assertTrue(harness.navigator.drilled.isEmpty())

        harness.session.actAs(AccessRoles.clusterAdmin, "shop")
        harness.session.accessCache.invalidateAll()
        assertEquals(ShellActionModel(), podView.state.value.actions.shell)
    }

    @Test
    fun deniedLogsStayVisibleWithTheMissingPermission() = runTest(dispatcher) {
        val access = DetailAccess { namespace, query ->
            val log = query.subresource == "log"
            if (log) AccessAnswer.Denied(MissingPermission(query, namespace, Fixtures.ada)) else AccessAnswer.Allowed
        }
        val viewModel = detailOf(pod, access = access)

        val logs = assertNotNull(viewModel.state.value.actions.logs)
        assertFalse(logs.enabled)
        // The log of a pod is asked for by the pod's name, and so is the command.
        assertEquals(MissingPermission(AccessQuery("get", "", "pods", "log", pod.name), "shop", Fixtures.ada), logs.missing)
        assertEquals(
            "kubectl auth can-i get pods/${pod.name} --subresource=log -n shop --as=ada@example.com --as-group=platform",
            logs.missing?.kubectl(),
        )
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
