package io.github.johnnycube.pock8s.feature.logs

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeLogPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.LogFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A cluster with a pod and a deployment whose log port the test drives, and the log viewer on top of it. */
class LogsHarness(val time: TestTime = TestTime()) {
    val cluster: ClusterId = ClusterId("lab")
    val sessions: FakeClusterSessions = FakeClusterSessions()
    val session = sessions.session(cluster)
    val port: FakeLogPort get() = session.logs
    val localNetwork: FakeLocalNetworkAccess = FakeLocalNetworkAccess()
    val clusters: FakeClusterRepository = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab")))

    /** On the log screen itself, so a failure that needs the login opens it ([FailurePrompt] drills only from there). */
    val navigator: RecordingNavigator = RecordingNavigator(Route.Logs(cluster, container))

    fun viewModel(
        computation: CoroutineDispatcher,
        target: LogTarget = container,
        options: LogOptions = LogOptions(),
        savedState: SavedStateHandle = SavedStateHandle(),
        limits: LogLimits = LogLimits(),
        label: String? = "LAB",
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): LogsViewModel = LogsUseCases(
        FollowLogs(sessions, time),
        RequestLocalNetworkAccess(localNetwork, sessions, clusters, FakeIdentityRepository()),
        ObserveClusters(clusters),
    ).viewModel(
        args = LogsArgs(cluster, target, options, clusterLabel = label),
        navigator = navigator,
        savedState = savedState,
        limits = limits,
        computation = computation,
        scope = scope,
    )

    /** The deployment `api` with running pods of [names], one container `api` each. */
    fun workloadWithPods(vararg names: String) {
        session.discovery.ready(Fixtures.catalog)
        session.resources.obj(deployment).value = ObjectState.Ready(LogFixtures.workload("api"))
        session.resources.table(GroupKind.POD, NamespaceScope.Named("shop"), Selectors(labels = "app=api")).value =
            ListState.Ready(Fixtures.podTable(*names.map { Fixtures.podRow(it) }.toTypedArray()))
    }

    companion object {
        val pod: ObjectRef = ObjectRef(GroupKind.POD, "shop", "api-1")
        val deployment: ObjectRef = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
        val container: LogTarget = LogTarget.Container(pod, "api")
        val workload: LogTarget = LogTarget.Workload(deployment)

        fun source(pod: String = "api-1", container: String = "api"): LogSource = LogSource("shop", pod, container)

        fun at(second: Int): Instant = Fixtures.Now + second.seconds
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
