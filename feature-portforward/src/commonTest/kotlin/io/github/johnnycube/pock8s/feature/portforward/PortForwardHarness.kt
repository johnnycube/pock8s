package io.github.johnnycube.pock8s.feature.portforward

import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeNotificationAccess
import io.github.johnnycube.pock8s.domain.testing.FakePortForwardPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.portforward.CheckForwardNotifications
import io.github.johnnycube.pock8s.domain.usecase.portforward.DismissPortForward
import io.github.johnnycube.pock8s.domain.usecase.portforward.ObservePortForwards
import io.github.johnnycube.pock8s.domain.usecase.portforward.RequestForwardNotifications
import io.github.johnnycube.pock8s.domain.usecase.portforward.ResolvePortForwardChoices
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import io.github.johnnycube.pock8s.domain.usecase.portforward.StopPortForward
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

/**
 * A lab cluster that writes without a window and a production cluster behind one, each with a pod `shop/api-1` that
 * declares an HTTP and a UDP port and a service `shop/api` in front of it, on the real guard, gate, registry and use
 * cases. Only the ports are fakes; the user may forward unless a test takes the permission away ([deny]).
 */
class PortForwardHarness(time: TimeSource.WithComparableMarks, context: CoroutineContext) {
    val lab: ClusterId = ClusterId("lab")
    val prod: ClusterId = ClusterId("prod")
    val verifier: FakeReauthProofVerifier = FakeReauthProofVerifier()
    val clusters: FakeClusterRepository = FakeClusterRepository(
        listOf(
            Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN),
            Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW),
        ),
    )
    val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    val window: WriteWindow = authority.window
    val guard: ActionGuard = authority.guard
    val sessions: FakeClusterSessions = FakeClusterSessions(time)
    val log: FakeActionLogStore = FakeActionLogStore()
    val prompt: FakeReauthPrompt = FakeReauthPrompt(verifier)
    val notifications: FakeNotificationAccess = FakeNotificationAccess()
    val forwards: PortForwards = PortForwards(time, context)
    val gate: WriteGate = authority.writeGate(clusters, sessions, log, TestTime(), SequentialIds())
    val useCases: PortForwardUseCases = PortForwardUseCases(
        ResolvePortForwardChoices(sessions),
        PlanWrite(clusters, guard, FakeClusterSettingsStore()),
        RequestWriteWindow(clusters, prompt, authority.openWriteWindow),
        StartPortForward(gate, forwards),
        ObservePortForwards(forwards),
        StopPortForward(forwards),
        DismissPortForward(forwards),
        CheckAccess(sessions),
        ObserveClusters(clusters),
        CheckForwardNotifications(notifications),
        RequestForwardNotifications(notifications),
    )
    val navigator: RecordingNavigator = RecordingNavigator(Route.Detail(lab, pod))

    init {
        for (cluster in listOf(lab, prod)) {
            val session = sessions.session(cluster)
            session.resources.obj(pod).value = ObjectState.Ready(podDetail)
            session.resources.obj(service).value = ObjectState.Ready(serviceDetail)
            session.resources.table(GroupKind.POD, NamespaceScope.Named("shop"), Selectors(labels = "app=api")).value =
                ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
            session.access.rules["shop"] = AccessRules(rules = listOf(ResourceRule(setOf("*"), setOf("*"), setOf("*"))))
        }
    }

    fun port(cluster: ClusterId = lab): FakePortForwardPort = sessions.session(cluster).portForward

    /** The user may read pods but not forward to them. */
    fun deny(cluster: ClusterId = lab) {
        sessions.session(cluster).access.rules["shop"] =
            AccessRules(rules = listOf(ResourceRule(setOf("get", "list"), setOf(""), setOf("pods"))))
    }

    fun route(cluster: ClusterId = lab, ref: ObjectRef = pod): Route.PortForward = Route.PortForward(cluster, ref)

    companion object {
        val pod: ObjectRef = ObjectRef(GroupKind.POD, "shop", "api-1")
        val service: ObjectRef = ObjectRef(GroupKind.SERVICE, "shop", "api")

        private fun port(number: Int, name: String, protocol: String? = null) = fields(
            *listOfNotNull(
                "containerPort" to FieldNode.Numeric(number.toString()),
                "name" to text(name),
                protocol?.let { "protocol" to text(it) },
            ).toTypedArray(),
        )

        val podDetail: ObjectDetail = ObjectDetail(
            ref = pod,
            uid = "uid-api-1",
            resourceVersion = "1",
            content = fields(
                "spec" to fields(
                    "containers" to FieldNode.Items(
                        listOf(
                            fields("name" to text("api"), "ports" to FieldNode.Items(listOf(port(8080, "http"), port(53, "dns", "UDP")))),
                        ),
                    ),
                ),
            ),
        )

        val serviceDetail: ObjectDetail = ObjectDetail(
            ref = service,
            uid = "uid-api",
            resourceVersion = "1",
            content = fields(
                "spec" to fields(
                    "selector" to fields("app" to text("api")),
                    "ports" to FieldNode.Items(
                        listOf(
                            fields("name" to text("https"), "port" to FieldNode.Numeric("443"), "targetPort" to FieldNode.Numeric("8443")),
                        ),
                    ),
                ),
            ),
        )
    }
}

/** Records drills instead of keeping a real back stack. */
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
