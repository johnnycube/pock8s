package io.github.johnnycube.pock8s.feature.terminal

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeExecPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.FakeShell
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * A lab cluster that writes without a window and a production cluster behind one, each with a pod `shop/api-1`, and the
 * terminal on top of the real guard, gate and exec use case. Only the exec port is a fake; [shells] plays a scripted
 * shell in every session it opens.
 */
class TerminalHarness(time: TimeSource.WithComparableMarks = TimeSource.Monotonic) {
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
    val gate: WriteGate = authority.writeGate(clusters, sessions, log, TestTime(), SequentialIds())
    val useCases: TerminalUseCases = TerminalUseCases(
        PlanWrite(clusters, guard, FakeClusterSettingsStore()),
        RequestWriteWindow(clusters, prompt, authority.openWriteWindow),
        OpenExecSession(gate),
        ObserveClusters(clusters),
    )

    /** The shells the sessions run, in the order they opened. */
    val shells: MutableList<FakeShell> = mutableListOf()

    init {
        listOf(lab, prod).forEach { cluster -> port(cluster).shell = { process -> shells += FakeShell(process) } }
    }

    fun port(cluster: ClusterId = lab): FakeExecPort = sessions.session(cluster).exec

    fun route(cluster: ClusterId = lab, container: String = "api"): Route.Terminal = Route.Terminal(cluster, pod, container)

    val navigator: RecordingNavigator = RecordingNavigator(Route.Detail(lab, pod))

    fun viewModel(
        terminal: CoroutineDispatcher,
        cluster: ClusterId = lab,
        savedState: SavedStateHandle = SavedStateHandle(),
        resizeDelay: Duration = TerminalViewModel.RESIZE_DELAY,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        drill: Boolean = true,
        container: String = "api",
        label: String? = clusters[cluster]?.profile?.code,
    ): TerminalViewModel {
        if (drill) navigator.drill(route(cluster, container))
        return TerminalViewModel(
            TerminalArgs.of(route(cluster, container), clusterLabel = label),
            useCases.planWrite,
            useCases.requestWriteWindow,
            useCases.openExecSession,
            navigator,
            savedState,
            terminal,
            resizeDelay,
            scope,
            useCases.observeClusters.code(cluster, label),
        )
    }

    companion object {
        val pod: ObjectRef = ObjectRef(GroupKind.POD, "shop", "api-1")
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
