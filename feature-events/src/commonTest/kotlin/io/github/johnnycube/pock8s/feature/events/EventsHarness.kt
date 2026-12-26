package io.github.johnnycube.pock8s.feature.events

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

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

class EventsHarness(val time: TestTime = TestTime()) {
    val cluster: ClusterId = ClusterId("lab")
    val sessions: FakeClusterSessions = FakeClusterSessions()
    val session = sessions.session(cluster)
    val navigator: RecordingNavigator = RecordingNavigator()
    val localNetwork: FakeLocalNetworkAccess = FakeLocalNetworkAccess()
    val clusters: FakeClusterRepository = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab")))

    fun stream(scope: NamespaceScope = shop): MutableStateFlow<EventsState> = session.events.stream(scope)

    fun viewModel(
        computation: CoroutineDispatcher,
        scope: NamespaceScope = shop,
        savedState: SavedStateHandle = SavedStateHandle(),
        viewModelScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        label: String? = "LAB",
    ): EventsViewModel = EventsUseCases(
        ObserveEvents(sessions, time),
        RequestLocalNetworkAccess(localNetwork, sessions, clusters, FakeIdentityRepository()),
        ObserveClusters(clusters),
    ).viewModel(
        args = EventsArgs(cluster, scope, clusterLabel = label),
        navigator = navigator,
        savedState = savedState,
        clock = time,
        ages = flowOf(time.now()),
        computation = computation,
        scope = viewModelScope,
    )

    companion object {
        val shop: NamespaceScope.Named = NamespaceScope.Named("shop")
        val pod: ObjectRef = ObjectRef(GroupKind.POD, "shop", "api-7d9c-x1")
        val otherPod: ObjectRef = ObjectRef(GroupKind.POD, "shop", "web-5f2a-k8")
        val deployment: ObjectRef = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")

        /** A realistic stream: a crash loop repeated on one pod, a scale event, a probe failure and an image pull. */
        val stream: List<KubeEvent> = listOf(
            Fixtures.event(
                "BackOff",
                pod,
                EventType.WARNING,
                count = 12,
                lastSeen = Fixtures.Now - 20.seconds,
                message = "Back-off restarting failed container api in pod api-7d9c-x1_shop",
                key = "e1",
            ),
            Fixtures.event(
                "BackOff",
                pod,
                EventType.WARNING,
                count = 3,
                lastSeen = Fixtures.Now - 4.minutes,
                message = "Back-off restarting failed container api",
                key = "e2",
            ),
            Fixtures.event(
                "Unhealthy",
                otherPod,
                EventType.WARNING,
                count = 2,
                lastSeen = Fixtures.Now - 2.minutes,
                message = "Readiness probe failed: HTTP probe failed with statuscode: 503",
                key = "e3",
            ),
            Fixtures.event(
                "ScalingReplicaSet",
                deployment,
                lastSeen = Fixtures.Now - 6.minutes,
                message = "Scaled up replica set api-7d9c to 3",
                key = "e4",
            ),
            Fixtures.event(
                "Pulled",
                otherPod,
                lastSeen = Fixtures.Now - 11.minutes,
                message = "Container image \"registry.example.com/web:2.0.1\" already present on machine",
                key = "e5",
            ),
        )

        /** [count] events over [objects] pods, for scrolling and restoration. */
        fun many(count: Int, objects: Int = 50): List<KubeEvent> = (0 until count).map { index ->
            val involved = ObjectRef(GroupKind.POD, "shop", "api-${(index % objects).toString().padStart(3, '0')}")
            Fixtures.event(
                reason = if (index % 3 == 0) "BackOff" else "Pulled",
                involved = involved,
                type = if (index % 3 == 0) EventType.WARNING else EventType.NORMAL,
                lastSeen = Fixtures.Now - (index * 7).seconds,
                key = "ev-$index",
            )
        }
    }
}
