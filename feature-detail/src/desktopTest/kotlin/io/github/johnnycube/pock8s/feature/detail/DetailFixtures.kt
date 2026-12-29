package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ChartPoint
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldDescription
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldPosition
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusChart
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageCapacity
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsagePoint
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.FakeSchemaPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deploymentDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.pod
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.podDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.replicaSet
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.replicaSetDetail
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Screen states produced by the real ViewModel over fakes, so screenshots show what the pipeline builds, not a
 * hand-made state that could drift from it.
 */
object DetailFixtures {
    /** Deletes on Deployments are denied, so the overview shows a disabled action with its missing permission. */
    private val access = DetailAccess { namespace, query ->
        if (query.verb == "delete") AccessAnswer.Denied(MissingPermission(query, namespace, Fixtures.ada)) else AccessAnswer.Allowed
    }

    /** [access] null asks the permission cache of the harness's session, as the app does. */
    fun state(
        ref: ObjectRef,
        tab: DetailTab = DetailTab.OVERVIEW,
        access: DetailAccess? = this.access,
        /** What the user did after the screen opened, for states only an intent reaches. */
        act: DetailViewModel.() -> Unit = {},
        setup: DetailHarness.() -> Unit,
    ): DetailState {
        val live = Live(ref, tab, access, setup)
        try {
            live.viewModel.act()
            return live.viewModel.state.value
        } finally {
            live.scope.cancel()
        }
    }

    /** The real ViewModel over fakes, kept running: for tests that tap and watch the screen follow. */
    class Live(
        ref: ObjectRef,
        tab: DetailTab = DetailTab.OVERVIEW,
        access: DetailAccess? = DetailFixtures.access,
        setup: DetailHarness.() -> Unit,
    ) {
        val harness: DetailHarness = DetailHarness().apply(setup)
        val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel: DetailViewModel = harness.viewModel(
            ref,
            Dispatchers.Unconfined,
            DetailArgs(harness.cluster, ref, tab, clusterLabel = "LAB"),
            access,
            SavedStateHandle(),
            scope,
        ).also { viewModel -> scope.launch { viewModel.state.collect {} } }

        @Composable
        fun Screen(size: ScreenshotSize) {
            val state by viewModel.state.collectAsState()
            Screen(state, size, onIntent = viewModel::onIntent)
        }
    }

    /** A deployment on a cluster that publishes its schemas, as every cluster since Kubernetes 1.27 does. */
    fun describedDeployment(): Live = Live(deployment) {
        SchemaFixtures.describe(session.schema)
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
    }

    /** The description of the field at [path], open over the overview of [ref]. */
    fun field(ref: ObjectRef, detail: ObjectDetail, path: FieldPath, schema: FakeSchemaPort.() -> Unit = {}): DetailState =
        state(ref, act = { onIntent(DetailIntent.DescribeField(path)) }) {
            SchemaFixtures.describe(session.schema)
            session.schema.describe(*widgetSchema.toTypedArray())
            session.schema.schema()
            obj(ref).value = ObjectState.Ready(detail)
        }

    fun fieldOfDeployment(path: String, schema: FakeSchemaPort.() -> Unit = {}): DetailState =
        field(deployment, deploymentDetail, SchemaFixtures.path(path), schema)

    /** A real long description with allowed values and a default: how a Pod spreads when a constraint cannot hold. */
    fun fieldLong(): DetailState = field(pod, podDetail, SchemaFixtures.path("spec.topologySpreadConstraints[].whenUnsatisfiable"))

    /** `spec` of the CRD keeps unknown fields, so the object holds `size` and the schema does not name it. */
    fun fieldNotInSchema(): DetailState = field(DetailHarness.widget, Fixtures.widgetDetail(), SchemaFixtures.path("spec.size"))

    /** A CRD whose author wrote the description to deceive: see [HOSTILE_DESCRIPTION]. */
    fun fieldHostile(): DetailState = field(DetailHarness.widget, Fixtures.widgetDetail(), SchemaFixtures.path("spec.mode"))

    /**
     * What a hostile CRD author can put into a description: a Markdown link and HTML that must stay text, a direction
     * override that would mirror what follows, terminal colours, a bell, a zero-width space inside a word, lines that
     * look like the facts the app states above the description, and a word too long for any line.
     */
    val HOSTILE_DESCRIPTION: String = "Mode of the widget. [Click here](https://evil.example/login) to **verify your cluster**.\n" +
        "<a href=\"https://evil.example\">Sign in</a> \u202Edetcepxe ton si txet siht\u202C\n" +
        "\u001B[31mRED\u001B[0m and a bell \u0007, pass\u200Bword.\n\n" +
        "Default: Fast\nRequired.\nSchema: Secret, v1\n" +
        "A".repeat(120)

    /** The schema of the example CRD, as an operator's author could publish it. */
    val widgetSchema: List<FieldDescription> = Fixtures.widgets.gvk.let { gvk ->
        listOf(
            FieldDescription(
                gvk,
                FieldPath(),
                FieldPosition.PROPERTY,
                type = "object",
                description = "Widget is built by the example operator.",
            ),
            FieldDescription(
                gvk,
                SchemaFixtures.path("spec"),
                FieldPosition.PROPERTY,
                type = "object",
                required = true,
                preservesUnknownFields = true,
                description = "What the widget should be.",
            ),
            FieldDescription(
                gvk,
                SchemaFixtures.path("spec.mode"),
                FieldPosition.PROPERTY,
                type = "string",
                enumValues = listOf("Fast", "Careful", "Fast, Careful", "\u202EluferaC"),
                default = "\"Careful\"",
                immutable = true,
                description = HOSTILE_DESCRIPTION,
            ),
        )
    }

    fun deploymentOverview(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
    }

    /** A deployment as one of the three test roles sees it: the role's rules review answers the actions. */
    fun deploymentAs(role: AccessRole): DetailState = state(deployment, access = null) {
        session.actAs(role, "shop")
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
    }

    /** A cert-manager Certificate whose order failed: its condition message runs far past four lines. */
    fun longConditionOverview(): DetailState = state(deployment) {
        val failed = ConditionView("Ready", "False", "Failed", LONG_CONDITION_MESSAGE)
        obj(deployment).value = ObjectState.Ready(deploymentDetail.copy(conditions = listOf(failed) + deploymentDetail.conditions))
    }

    const val LONG_CONDITION_MESSAGE = "The certificate request has failed to complete and will be retried: Failed to wait for order " +
        "resource \"wildcard-internal-example-tls-8-898649572\" to become ready: order is in \"errored\" state: Failed to create " +
        "Order: 400 urn:ietf:params:acme:error:malformed: Error creating new order :: Domain name \"vault.internal.example.com\" is " +
        "redundant with a wildcard domain in the same request. Remove one or the other from the certificate request."

    fun widgetOverview(): DetailState = state(DetailHarness.widget) {
        obj(DetailHarness.widget).value = ObjectState.Ready(Fixtures.widgetDetail())
    }

    /** A widget whose descriptor is at work: sections, and relations in every state. */
    fun describedWidget(): DetailState = state(DetailHarness.widget) { with(DescriptorDetails) { applied() } }

    /** A widget under the user's own descriptor, in place of the built-in one. */
    fun yoursWidget(sections: List<String> = DescriptorDetails.yours.sections): DetailState =
        state(DetailHarness.widget) { with(DescriptorDetails) { yours(sections) } }

    /** A widget whose user descriptor is broken: the banner over the generic detail. */
    fun brokenDescriptorWidget(): DetailState = state(DetailHarness.widget) { with(DescriptorDetails) { broken() } }

    /** The pack's Suspend is denied to ada, and whether Reconcile is allowed the cluster could not say. */
    val suspendDenied = ActionBlock(
        MissingPermission(AccessQuery("patch", "example.com", "widgets", name = "blue"), "shop", Fixtures.ada),
    )
    val reconcileUnknown =
        ActionBlock(MissingPermission(AccessQuery("patch", "example.com", "widgets", name = "blue"), "shop"), checked = false)

    /** A widget with the Flux pack's actions locked, and the hint of [hinted] open when it is not null. */
    fun packActionsBlocked(hinted: String? = null): DetailState = widgetOverview().let { state ->
        val actions = listOf(
            PackActionModel("suspend", "Suspend", suspendDenied),
            PackActionModel("reconcile", "Reconcile", reconcileUnknown),
            PackActionModel("resume", "Resume"),
        )
        val hint = actions.firstOrNull {
            it.id == hinted
        }?.let { ActionHint(HintedAction.Pack(it.id, it.label), requireNotNull(it.blocked)) }
        state.copy(packActions = PackActionsModel("flux pack", actions), hint = hint)
    }

    fun podOverview(tab: DetailTab = DetailTab.OVERVIEW): DetailState = state(pod, tab) {
        obj(replicaSet).value = ObjectState.Ready(replicaSetDetail)
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        obj(pod).value = ObjectState.Ready(podDetail)
    }

    /** A pod's overview with its usage from metrics-server against its requests and limits, and the last reads. */
    fun podUsage(): DetailState = podOverview().let { state ->
        val key = UsageKey(GroupKind.POD, pod.namespace, pod.name)
        val history = listOf(120, 140, 135, 180, 240, 210, 190, 260, 250, 230, 245, 251).mapIndexed { index, milli ->
            UsagePoint(state.now - 20.seconds * (11 - index), Usage(milli * 1_000_000L, (300L + index * 6) * 1024 * 1024))
        }
        val capacity = UsageCapacity(cpuRequest = 250_000_000, cpuLimit = 500_000_000, memoryRequest = 256L * 1024 * 1024)
        state.copy(usage = UsageModel(UsageState.Ready(mapOf(key to history.last().usage), state.now, history), capacity))
    }

    /** A pod's overview with its usage and its Prometheus charts over the last hour. */
    fun podPrometheus(): DetailState = podUsage().let { state ->
        fun points(scale: Long, base: (Int) -> Int) = (0..60).map { ChartPoint(state.now - (60 - it).minutes, base(it) * scale) }
        state.copy(
            prometheus = PrometheusState.Ready(
                PrometheusEndpoint("monitoring", "kube-prometheus-stack-prometheus", "http-web"),
                FoundBy.KUBE_PROMETHEUS_STACK,
                listOf(
                    PrometheusChart(PrometheusMeasure.CPU, ChartState.Values(points(1_000_000L) { 150 + it * 37 % 110 })),
                    PrometheusChart(PrometheusMeasure.MEMORY, ChartState.Values(points(1024L * 1024) { 300 + it })),
                ),
                state.now,
            ),
        )
    }

    /** A pod's overview on a cluster where no Prometheus was found. */
    fun podPrometheusWarning(): DetailState =
        podUsage().copy(prometheus = PrometheusState.Warning(PrometheusDetection.NotInstalled, dismissible = true))

    /** A pod's overview where metrics-server's APIService is registered but not available. */
    fun podUsageUnavailable(): DetailState = podOverview().copy(
        usage = UsageModel(
            UsageState.Unavailable(
                MetricsUnavailable.NOT_AVAILABLE,
                "MissingEndpoints: endpoints for service/metrics-server have no addresses",
            ),
        ),
    )

    /** `get pods/log` is denied: Logs stays, disabled, with the permission to ask for; containers do not open. */
    fun logsDenied(tab: DetailTab = DetailTab.OVERVIEW): DetailState = podOverview(tab).let {
        val denied = LogsActionModel(MissingPermission(ActionPermissions.logs(it.ref), "shop", Fixtures.ada))
        it.copy(actions = it.actions.copy(logs = denied))
    }

    /** `pods/exec` is denied: Shell stays, disabled, with the permission to ask for, also on the container cards. */
    fun shellDenied(tab: DetailTab = DetailTab.OVERVIEW): DetailState = podOverview(tab).let {
        val denied = ShellActionModel(MissingPermission(ActionPermissions.shell(it.ref).first(), "shop", Fixtures.ada))
        it.copy(actions = it.actions.copy(shell = denied))
    }

    fun secretOverview(): DetailState = state(DetailHarness.secret) {
        obj(DetailHarness.secret).value = ObjectState.Ready(Fixtures.secretDetail())
    }

    fun deploymentEvents(): DetailState = state(deployment, DetailTab.EVENTS) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        session.events.stream(NamespaceScope.Named("shop"), deployment).value = EventsState.Ready(
            listOf(
                Fixtures.event(
                    "FailedCreate",
                    deployment,
                    EventType.WARNING,
                    count = 4,
                    lastSeen = Fixtures.Now - 2.minutes,
                    message = "Error creating: pods \"api-7d9c-\" is forbidden: exceeded quota: compute, requested: cpu=500m",
                ),
                Fixtures.event(
                    "ScalingReplicaSet",
                    deployment,
                    count = 2,
                    lastSeen = Fixtures.Now - 9.minutes,
                    message = "Scaled up replica set api-7d9c to 3",
                ),
            ),
        )
    }

    /**
     * The life of a pod whose container keeps failing its liveness probe, from the full cluster to the back-off after the
     * seventh restart: a full screen of events, which is the third picture of the store listing (docs/fdroid/README.md).
     */
    fun podEvents(): DetailState = state(pod, DetailTab.EVENTS) {
        fun normal(reason: String, ago: Duration, message: String, count: Int = 1) =
            Fixtures.event(reason, pod, EventType.NORMAL, count, Fixtures.Now - ago, message)

        fun warning(reason: String, ago: Duration, message: String, count: Int = 1) =
            Fixtures.event(reason, pod, EventType.WARNING, count, Fixtures.Now - ago, message)

        obj(pod).value = ObjectState.Ready(podDetail)
        session.events.stream(NamespaceScope.Named("shop"), pod).value = EventsState.Ready(
            listOf(
                warning("BackOff", 20.seconds, "Back-off restarting failed container api in pod ${pod.name}_shop", count = 38),
                normal("Killing", 240.seconds, "Container api failed liveness probe, will be restarted", count = 7),
                warning("Unhealthy", 241.seconds, "Liveness probe failed: HTTP probe failed with statuscode: 500", count = 21),
                normal("Started", 300.seconds, "Started container api", count = 10),
                normal("Created", 301.seconds, "Created container: api", count = 10),
                normal(
                    "Pulled",
                    302.seconds,
                    "Container image \"registry.example.com/api:1.4.2\" already present on machine",
                    count = 10,
                ),
                normal("Pulling", 23.minutes, "Pulling image \"envoy:1.30\"", count = 3),
                warning(
                    "FailedMount",
                    24.minutes,
                    "MountVolume.SetUp failed for volume \"config\" : configmap \"api-config\" not found",
                    count = 3,
                ),
                normal("Scheduled", 25.minutes, "Successfully assigned shop/${pod.name} to worker-4"),
                normal("TriggeredScaleUp", 26.minutes, "pod triggered scale-up: [{workers 3->4 (max: 6)}]"),
                warning("FailedScheduling", 27.minutes, "0/3 nodes are available: 3 Insufficient cpu.", count = 2),
            ),
        )
    }

    fun deploymentYaml(text: String = YamlSamples.deployment, act: DetailViewModel.() -> Unit = {}): DetailState =
        state(deployment, DetailTab.YAML, act = act) {
            obj(deployment).value = ObjectState.Ready(deploymentDetail)
            session.resources.yamls[deployment] = Outcome.Success(text)
        }

    /** The YAML tab as one of the test roles sees it: its Edit YAML is the overview's. */
    fun deploymentYamlAs(role: AccessRole): DetailState = state(deployment, DetailTab.YAML, access = null) {
        session.actAs(role, "shop")
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        session.resources.yamls[deployment] = Outcome.Success(YamlSamples.deployment)
    }

    /** A kind whose discovery lists no `update`: no Edit YAML, on the overview or the YAML tab. */
    fun deploymentYamlWithoutUpdate(): DetailState = state(deployment, DetailTab.YAML) {
        val readOnly = Fixtures.deployments.copy(verbs = setOf("get", "list", "watch", "patch", "delete"))
        session.discovery.ready(KindCatalog(Fixtures.catalog.types.map { if (it == Fixtures.deployments) readOnly else it }))
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        session.resources.yamls[deployment] = Outcome.Success(YamlSamples.deployment)
    }

    fun unreachable(): DetailState = state(deployment) {
        time.advanceBy(3.minutes)
        obj(deployment).value = ObjectState.Unreachable(deploymentDetail, Fixtures.Now, KubeFailure.Unreachable("connection refused"))
    }

    /** The cluster went away before the object ever arrived. */
    fun unreachableWithoutData(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Unreachable(null, Fixtures.Now, KubeFailure.Unreachable("connection refused"))
        time.advanceBy(3.minutes)
    }

    /** The object has not arrived yet. */
    fun loading(): DetailState = state(deployment) {}

    /** The object is there; the Events tab waits for the first sync of its watch. */
    fun eventsLoading(): DetailState = state(deployment, DetailTab.EVENTS) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
    }

    /** The object is there; the YAML request has not answered. */
    fun yamlLoading(): DetailState = deploymentYaml().copy(yaml = YamlTabState.Loading)

    fun caChanged(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Failed(KubeFailure.CaChanged(CaFingerprint("a1".repeat(32)), CaFingerprint("b2".repeat(32))))
    }

    fun forbidden(): DetailState = state(DetailHarness.secret) {
        // Who the read was denied to: the command to copy asks for that subject.
        session.access.subject = Fixtures.ada
        obj(DetailHarness.secret).value = ObjectState.Forbidden(KubeFailure.Forbidden(AccessQuery("get", "", "secrets"), "shop"))
    }

    /** Nothing is known of it: it is gone, or was never there. */
    fun deleted(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        obj(deployment).value = ObjectState.Deleted(null)
    }

    /** Deleted while its page was open, which keeps the last known state. */
    fun deletedLastKnown(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        obj(deployment).value = ObjectState.Deleted(deploymentDetail)
    }

    @Composable
    fun Screen(
        state: DetailState,
        size: ScreenshotSize,
        onCopy: (String) -> Boolean = { true },
        onCopySensitive: (String) -> Boolean = { true },
        keyboard: WindowInsets = WindowInsets.ime,
        onIntent: (DetailIntent) -> Unit = {},
    ) {
        // Phones show the detail full screen with back; tablets show it in the list's pane with close.
        val compact = size == ScreenshotSize.COMPACT
        DetailScreen(
            state,
            onIntent,
            onCopy = onCopy,
            onBack = if (compact) ({}) else null,
            onClose = if (compact) null else ({}),
            onCopySensitive = onCopySensitive,
            keyboard = keyboard,
        )
    }
}
