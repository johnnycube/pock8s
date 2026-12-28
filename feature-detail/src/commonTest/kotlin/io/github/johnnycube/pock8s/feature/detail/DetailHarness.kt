package io.github.johnnycube.pock8s.feature.detail

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPacks
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecretValuePort
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import io.github.johnnycube.pock8s.domain.usecase.access.ObserveAccessChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolveDrill
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedObject
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.resource.DescribeField
import io.github.johnnycube.pock8s.domain.usecase.resource.GetObjectYaml
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSecretReveal
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.ReadRolloutHistory
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ConfirmedWrites
import io.github.johnnycube.pock8s.ui.action.PackActionUseCases
import io.github.johnnycube.pock8s.ui.action.StandardActionUseCases
import io.github.johnnycube.pock8s.ui.metrics.PrometheusFeed
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/** Records every move instead of keeping a real back stack. */
class RecordingNavigator(root: Route = Route.Home) : Navigator {
    private val mutableStack = MutableStateFlow(DrillStack(root))
    override val stack: StateFlow<DrillStack> = mutableStack
    val drilled: MutableList<Route> = mutableListOf()

    override fun navigate(route: Route) {
        mutableStack.value = DrillStack(route)
    }

    override fun drill(route: Route) {
        drilled += route
        mutableStack.value = mutableStack.value.push(route)
    }

    override fun back(): Boolean {
        val canPop = mutableStack.value.canPop
        mutableStack.value = mutableStack.value.pop()
        return canPop
    }

    override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) {
        mutableStack.value = mutableStack.value.withLabelFilter(list, selector)
    }

    override fun reset(root: Route) {
        mutableStack.value = DrillStack(root)
    }
}

/** One cluster with discovery ready and the detail use cases wired to fakes. */
class DetailHarness(
    val time: TestTime = TestTime(),
    /** Those of another rig, where a test has the detail and the editor on one cluster. */
    val sessions: FakeClusterSessions = FakeClusterSessions(),
) {
    val cluster: ClusterId = ClusterId("lab")
    val session = sessions.session(cluster).also { it.discovery.ready(Fixtures.catalog) }
    val store: FakeNavigationStateStore = FakeNavigationStateStore()
    val navigator: RecordingNavigator = RecordingNavigator()
    val localNetwork: FakeLocalNetworkAccess = FakeLocalNetworkAccess()
    val clusters: FakeClusterRepository = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab")))

    fun obj(ref: ObjectRef): MutableStateFlow<ObjectState> = session.resources.obj(ref)

    /** The app's descriptors: none until a test publishes a catalog. */
    val descriptors: FakeDescriptorRuntime = FakeDescriptorRuntime()

    /** The standard actions as the app wires them, on the harness's fake sessions: plan, dry run and gate. */
    val log: FakeActionLogStore = FakeActionLogStore()
    val verifier: FakeReauthProofVerifier = FakeReauthProofVerifier(time)
    val authority: TestWriteAuthority = TestWriteAuthority(time, verifier, FakeSha256, clusters)

    /**
     * The reveal of a Secret's values, on the harness's fake session: the prompt passes unless [prompt] says otherwise,
     * and records what it was asked for; the port takes only this authority's grants.
     */
    val prompted: MutableList<ReauthPurpose> = mutableListOf()
    var prompt: ReauthPrompt = ReauthPrompt { purpose ->
        prompted += purpose
        Outcome.Success(verifier.issue(purpose))
    }
    val securityLog: FakeSecurityLog = FakeSecurityLog()
    val secretValues: FakeSecretValuePort = session.secretValues.apply { reveals = authority.secretReveals }
    private val requestSecretReveal = RequestSecretReveal({ purpose -> prompt.authenticate(purpose) }, authority.openSecretReveal)
    private val revealSecretValue = authority.revealSecretValue(sessions, securityLog, time)
    val writeWindow: WriteWindow = authority.window

    /** The app's owner of confirmed writes, on the main dispatcher as in the app. */
    val writes: ConfirmedWrites by lazy { ConfirmedWrites(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) }
    val standardActions: StandardActionUseCases by lazy {
        val guard = authority.guard
        StandardActionUseCases(
            ObserveObject(sessions, time),
            ReadRolloutHistory(sessions),
            PrepareAction(sessions, time, SequentialIds()),
            PlanWrite(clusters, guard, FakeClusterSettingsStore()),
            authority.previewWrite(clusters, sessions, log, time, SequentialIds()),
            authority.writeGate(clusters, sessions, log, time, SequentialIds()),
            RequestWriteWindow(clusters, { purpose -> Outcome.Success(verifier.issue(purpose)) }, authority.openWriteWindow),
            ObserveClusters(clusters),
            writes,
        )
    }

    /** The built-in packs the action log's origin fingerprints: one, as the tests' descriptors name it. */
    val packs: DescriptorPacks = DescriptorPacks { listOf(DescriptorSource(DescriptorOrigin.BUILT_IN, "flux pack", PACK_TEXT)) }

    /**
     * Holds the pack gate's send while set: the gate opens the session after the confirmation and before `Sending`, so a
     * test can act while a send is confirmed but not yet out.
     */
    var packSendHold: CompletableDeferred<Unit>? = null
    private val packGateSessions = object : ClusterSessions by sessions {
        override suspend fun open(id: ClusterId): Outcome<ClusterSession> {
            packSendHold?.await()
            return sessions.open(id)
        }
    }

    /** A built-in pack's actions as the app wires them: the domain's descriptor use cases on the same gate. */
    val packActions: PackActionUseCases by lazy {
        val guard = authority.guard
        PackActionUseCases(
            PrepareDescriptorAction(sessions, descriptors, time, packs, FakeSha256),
            PreviewDescriptorAction(
                authority.previewWrite(clusters, sessions, log, time, SequentialIds()),
                PlanWrite(clusters, guard, FakeClusterSettingsStore()),
                guard,
            ),
            RunDescriptorAction(authority.writeGate(clusters, packGateSessions, log, time, SequentialIds()), guard),
            RequestWriteWindow(clusters, { purpose -> Outcome.Success(verifier.issue(purpose)) }, authority.openWriteWindow),
            ObserveClusters(clusters),
            writes,
        )
    }

    /** metrics-server's usage, off unless a test sets it: the detail then shows no usage section. */
    var usage: UsageFeed? = null

    /** The Prometheus charts, off unless a test sets it: the detail then shows no Prometheus section. */
    var prometheus: PrometheusFeed? = null

    fun viewModel(
        ref: ObjectRef,
        computation: CoroutineDispatcher,
        args: DetailArgs = DetailArgs(cluster, ref),
        access: DetailAccess? = null,
        savedState: SavedStateHandle = SavedStateHandle(),
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        revealTicks: Flow<Unit> = emptyFlow(),
    ): DetailViewModel = DetailUseCases(
        observeObject = ObserveObject(sessions, time),
        observeEvents = ObserveEvents(sessions, time),
        getObjectYaml = GetObjectYaml(sessions),
        observeKinds = ObserveKinds(sessions),
        resolveDrill = ResolveDrill(sessions),
        switchNamespace = SwitchNamespace(store),
        requestLocalNetworkAccess = RequestLocalNetworkAccess(localNetwork, sessions, clusters, FakeIdentityRepository()),
        observeClusters = ObserveClusters(clusters),
        checkAccess = CheckAccess(sessions),
        observeAccessChanges = ObserveAccessChanges(sessions),
        describeField = DescribeField(sessions),
        standardActions = standardActions,
        requestSecretReveal = requestSecretReveal,
        revealSecretValue = revealSecretValue,
        observeDescribedObject = ObserveDescribedObject(sessions, descriptors),
        packActions = packActions,
        observeUsage = usage,
        prometheus = prometheus,
    ).let { useCases ->
        val ages = flowOf(time.now())
        // Without an answer of its own the detail asks the session's permission cache, as the app does.
        if (access == null) {
            useCases.viewModel(
                args,
                navigator,
                savedState,
                clock = time,
                ages = ages,
                computation = computation,
                scope = scope,
                revealTicks = revealTicks,
            )
        } else {
            useCases.viewModel(args, navigator, savedState, access, time, ages, computation, scope, revealTicks)
        }
    }

    companion object {
        val deployment: ObjectRef = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
        val replicaSet: ObjectRef = ObjectRef(GroupKind("apps", "ReplicaSet"), "shop", "api-7d9c")
        val pod: ObjectRef = ObjectRef(GroupKind.POD, "shop", "api-7d9c-x1")
        val widget: ObjectRef = ObjectRef(Fixtures.widgets.groupKind, "shop", "blue")
        const val PACK_TEXT: String = "the flux pack's text"
        val secret: ObjectRef = ObjectRef(GroupKind.SECRET, "shop", "db")

        /** The Fixtures deployment with what a real one reports: labels, conditions, a status. */
        val deploymentDetail: ObjectDetail = Fixtures.deploymentDetail().let { base ->
            base.copy(
                labels = mapOf("app" to "api", "team" to "shop"),
                annotations = mapOf("deployment.kubernetes.io/revision" to "4"),
                conditions = listOf(
                    ConditionView("Available", "True", "MinimumReplicasAvailable", "Deployment has minimum availability."),
                    ConditionView("Progressing", "True", "NewReplicaSetAvailable", null),
                ),
                health = HealthVerdict(HealthState.HEALTHY, "Available"),
                content = FieldNode.Fields(base.content.entries + Field("status", fields("readyReplicas" to FieldNode.Numeric("3")))),
            )
        }

        val replicaSetDetail: ObjectDetail = ObjectDetail(
            ref = replicaSet,
            uid = "uid-rs",
            resourceVersion = "11",
            owners = listOf(OwnerRef(deployment, "uid-deploy-api", controller = true)),
        )

        /** A Pod owned by [replicaSet] with an init container, a crashing and a running container. */
        val podDetail: ObjectDetail = ObjectDetail(
            ref = pod,
            uid = "uid-pod",
            resourceVersion = "99",
            owners = listOf(OwnerRef(replicaSet, "uid-rs", controller = true)),
            health = HealthVerdict(HealthState.FAILED, "CrashLoopBackOff"),
            content = fields(
                "spec" to fields(
                    "initContainers" to FieldNode.Items(listOf(fields("name" to text("migrate"), "image" to text("api:1.4.2")))),
                    "containers" to FieldNode.Items(
                        listOf(
                            fields(
                                "name" to text("api"),
                                "image" to text("registry.example.com/api:1.4.2"),
                                "ports" to FieldNode.Items(
                                    listOf(
                                        fields(
                                            "name" to text("http"),
                                            "containerPort" to FieldNode.Numeric("8080"),
                                        ),
                                    ),
                                ),
                            ),
                            fields("name" to text("sidecar"), "image" to text("envoy:1.30")),
                        ),
                    ),
                ),
                "status" to fields(
                    "initContainerStatuses" to FieldNode.Items(
                        listOf(
                            fields(
                                "name" to text("migrate"),
                                "ready" to FieldNode.Bool(false),
                                "restartCount" to FieldNode.Numeric("0"),
                                "state" to fields(
                                    "terminated" to fields(
                                        "exitCode" to FieldNode.Numeric("0"),
                                        "reason" to text("Completed"),
                                    ),
                                ),
                            ),
                        ),
                    ),
                    "containerStatuses" to FieldNode.Items(
                        listOf(
                            fields(
                                "name" to text("api"),
                                "ready" to FieldNode.Bool(false),
                                "restartCount" to FieldNode.Numeric("7"),
                                "state" to fields("waiting" to fields("reason" to text("CrashLoopBackOff"))),
                            ),
                            fields(
                                "name" to text("sidecar"),
                                "ready" to FieldNode.Bool(true),
                                "restartCount" to FieldNode.Numeric("0"),
                                "state" to fields("running" to fields("startedAt" to text("2026-12-05T09:00:00Z"))),
                            ),
                        ),
                    ),
                ),
            ),
        )
    }
}
