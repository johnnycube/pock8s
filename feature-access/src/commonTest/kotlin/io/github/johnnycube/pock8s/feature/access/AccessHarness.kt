package io.github.johnnycube.pock8s.feature.access

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.domain.usecase.access.InvalidateAccess
import io.github.johnnycube.pock8s.domain.usecase.access.ObserveAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

/** One cluster whose session answers the reviews as one of the three test roles, with My Access wired to fakes. */
class AccessHarness(role: AccessRole? = null) {
    val cluster: ClusterId = ClusterId("lab")
    val sessions: FakeClusterSessions = FakeClusterSessions()
    val session = sessions.session(cluster).also { session -> role?.let { session.actAs(it, NAMESPACE) } }
    val navigator: RecordingNavigator = RecordingNavigator()
    val localNetwork: FakeLocalNetworkAccess = FakeLocalNetworkAccess()
    val clusters: FakeClusterRepository = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab")))

    fun viewModel(
        computation: CoroutineDispatcher,
        namespace: String = NAMESPACE,
        label: String? = "LAB",
        viewModelScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): AccessViewModel = AccessUseCases(
        observeAccess = ObserveAccess(sessions),
        invalidateAccess = InvalidateAccess(sessions),
        requestLocalNetworkAccess = RequestLocalNetworkAccess(localNetwork, sessions, clusters, FakeIdentityRepository()),
        observeClusters = ObserveClusters(clusters),
    ).viewModel(AccessArgs(cluster, namespace, clusterLabel = label), navigator, computation, viewModelScope)

    companion object {
        const val NAMESPACE = "shop"

        /** What a cluster with a webhook authorizer answers. */
        const val WEBHOOK_REASON = "webhook authorizer does not support user rule resolution"
    }
}
