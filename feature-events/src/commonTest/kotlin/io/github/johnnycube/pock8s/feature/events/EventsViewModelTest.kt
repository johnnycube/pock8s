package io.github.johnnycube.pock8s.feature.events

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.events.EventsHarness.Companion.otherPod
import io.github.johnnycube.pock8s.feature.events.EventsHarness.Companion.pod
import io.github.johnnycube.pock8s.feature.events.EventsHarness.Companion.stream
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EventsViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = EventsHarness()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.events(
        scope: NamespaceScope = EventsHarness.shop,
        savedState: SavedStateHandle = SavedStateHandle(),
    ): EventsViewModel {
        val viewModel = harness.viewModel(dispatcher, scope, savedState)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    /** Acceptance M3-6, grouping: repeats of one object and reason are one line with the summed count and last seen. */
    @Test
    fun repeatedEventsAreGroupedByObjectAndReason() = runTest(dispatcher) {
        val viewModel = events()
        harness.stream().value = EventsState.Ready(stream)

        val rows = viewModel.state.value.rows
        assertEquals(listOf("BackOff", "Unhealthy", "ScalingReplicaSet", "Pulled"), rows.map { it.reason }, "newest group first")
        val backOff = rows.first()
        assertEquals(pod, backOff.involved)
        assertEquals(15, backOff.count)
        assertEquals(Fixtures.Now - kotlin.time.Duration.parse("20s"), backOff.lastSeen)
        assertEquals("Back-off restarting failed container api in pod api-7d9c-x1_shop", backOff.message, "the latest message")
        assertEquals(5, viewModel.state.value.total)
        assertEquals(3, viewModel.state.value.warnings)
    }

    /** Anyone who may create Events chooses these words: two groups never share the key of a list row, which crashes the list. */
    @Test
    fun craftedEventsNeverShareARowsKey() = runTest(dispatcher) {
        fun event(key: String, name: String, reason: String, namespace: String? = "shop", group: String = "") =
            KubeEvent(key, ObjectRef(GroupKind(group, "Pod"), namespace, name), EventType.NORMAL, reason, "")
        val viewModel = events()
        harness.stream().value = EventsState.Ready(
            listOf(
                event("e1", "x", "a/b"),
                event("e2", "x/a", "b"),
                event("e3", "x", "1:b"),
                event("e4", "x1:", "b"),
                event("e5", "x", "a", namespace = null),
                event("e6", "x", "a", namespace = "null"),
                event("e7", "x", "a", namespace = "-"),
                event("e8", "x", "a", namespace = "-", group = "-"),
            ),
        )

        val keys = viewModel.state.value.rows.map { it.key }
        assertEquals(8, keys.size)
        assertEquals(keys.size, keys.toSet().size, "$keys")
    }

    /** Without a uid an Event is known by its name only, and a faulty or hostile server may give one name twice. */
    @Test
    fun ungroupedEventsNeverShareARowsKey() = runTest(dispatcher) {
        val event = KubeEvent("shop/web.1", ObjectRef(GroupKind("", "Pod"), "shop", "web"), EventType.NORMAL, "Pulled", "")
        val viewModel = events()
        viewModel.onIntent(EventsIntent.ToggleGrouped)
        harness.stream().value = EventsState.Ready(listOf(event, event.copy(reason = "Started"), event.copy(key = "uid-1")))

        val keys = viewModel.state.value.rows.map { it.key }
        assertEquals(3, keys.size)
        assertEquals(3, keys.toSet().size, "$keys")
    }

    @Test
    fun ungroupedShowsEveryEvent() = runTest(dispatcher) {
        val viewModel = events()
        harness.stream().value = EventsState.Ready(stream)

        viewModel.onIntent(EventsIntent.ToggleGrouped)

        assertEquals(listOf("e1", "e3", "e2", "e4", "e5"), viewModel.state.value.rows.map { it.key.substringAfterLast(':') })
        assertEquals("kubelet", viewModel.state.value.rows.first().source)
    }

    /** Acceptance M3-6, warning filter: only warnings remain, without reopening the watch, and the counts stay. */
    @Test
    fun warningFilterKeepsOnlyWarnings() = runTest(dispatcher) {
        val viewModel = events()
        harness.stream().value = EventsState.Ready(stream)

        viewModel.onIntent(EventsIntent.ToggleWarnings)

        val state = viewModel.state.value
        assertTrue(state.warningsOnly)
        assertEquals(listOf("BackOff", "Unhealthy"), state.rows.map { it.reason })
        assertTrue(state.rows.all { it.type == EventType.WARNING })
        assertEquals(5, state.total)
        assertEquals(EventsContent.Rows, state.content)
    }

    @Test
    fun noWarningsIsFilteredEmptyNotEmpty() = runTest(dispatcher) {
        val viewModel = events()
        harness.stream().value = EventsState.Ready(stream.filter { it.type == EventType.NORMAL })
        viewModel.onIntent(EventsIntent.ToggleWarnings)
        assertEquals(EventsContent.FilteredEmpty, viewModel.state.value.content)

        harness.stream().value = EventsState.Ready(emptyList())
        assertEquals(EventsContent.Empty, viewModel.state.value.content)
    }

    /** Acceptance M3-6, live updates: a new event shows as soon as the port emits it, with no delay of its own. */
    @Test
    fun newEventsAppearWithoutDelay() = runTest(dispatcher) {
        val viewModel = events()
        val port = harness.stream()
        port.value = EventsState.Ready(stream)
        val before = testScheduler.currentTime

        port.value = EventsState.Ready(listOf(Fixtures.event("OOMKilling", otherPod, EventType.WARNING, key = "e6")) + stream)

        assertEquals("OOMKilling", viewModel.state.value.rows.first().reason)
        assertEquals(before, testScheduler.currentTime)
    }

    @Test
    fun statesAreDistinct() = runTest(dispatcher) {
        val viewModel = events()
        assertEquals(EventsContent.Syncing, viewModel.state.value.content)

        val denied = KubeFailure.Forbidden(AccessQuery("list", "", "events"), "shop")
        harness.stream().value = EventsState.Forbidden(denied)
        assertEquals(EventsPhase.Forbidden(denied), viewModel.state.value.phase)
        assertEquals(EventsContent.Forbidden, viewModel.state.value.content)
        assertEquals(null, denied.query.asKubectl("shop", denied.subject), "nobody to ask for: no command")

        // Once the server has said who the credential is, the denial names that subject for the admin's command.
        harness.session.access.subject = Fixtures.ada
        harness.stream().value = EventsState.Syncing
        harness.stream().value = EventsState.Forbidden(denied)
        val identified = assertIs<EventsPhase.Forbidden>(viewModel.state.value.phase).failure
        assertEquals(
            "kubectl auth can-i list events -n shop --as=ada@example.com --as-group=platform",
            identified.query.asKubectl(identified.namespace, identified.subject),
        )

        harness.stream().value = EventsState.Unreachable(stream, Fixtures.Now, KubeFailure.Unreachable("no route to host"))
        assertIs<EventsPhase.Unreachable>(viewModel.state.value.phase)
        assertEquals(EventsContent.Rows, viewModel.state.value.content, "stale rows stay")

        harness.stream().value = EventsState.Unreachable(emptyList(), Fixtures.Now, KubeFailure.Unreachable("no route to host"))
        assertEquals(EventsContent.UnreachableNoData, viewModel.state.value.content)

        harness.stream().value = EventsState.Failed(KubeFailure.Server(500, "boom"))
        assertEquals(EventsContent.Failed, viewModel.state.value.content)
    }

    @Test
    fun aRowOpensItsObjectOnTheEventsTab() = runTest(dispatcher) {
        val viewModel = events()
        viewModel.onIntent(EventsIntent.OpenInvolved(pod))
        assertEquals(Route.Detail(harness.cluster, pod, DetailTab.EVENTS), harness.navigator.drilled.single())
    }

    @Test
    fun togglesSurviveProcessDeath() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val first = events(savedState = saved)
        first.onIntent(EventsIntent.ToggleWarnings)
        first.onIntent(EventsIntent.ToggleGrouped)

        val recreated = events(savedState = saved)

        assertTrue(recreated.state.value.warningsOnly)
        assertTrue(!recreated.state.value.grouped)
    }

    @Test
    fun watchesTheChosenScope() = runTest(dispatcher) {
        val viewModel = events(NamespaceScope.All)
        harness.stream(NamespaceScope.All).value = EventsState.Ready(stream)
        assertEquals(4, viewModel.state.value.rows.size)
        assertEquals(NamespaceScope.All, viewModel.state.value.scope)
    }

    /** Spec, "Loading and waiting": the bar runs while the stream syncs or reconnects, never for a running watch. */
    @Test
    fun activityFollowsTheWatch() = runTest(dispatcher) {
        val viewModel = events()
        assertEquals(EventsActivity.LOADING, viewModel.state.value.activity)

        harness.stream().value = EventsState.Ready(stream)
        assertNull(viewModel.state.value.activity)

        harness.stream().value = EventsState.Unreachable(stream, Fixtures.Now, KubeFailure.Unreachable("no route to host"))
        assertEquals(EventsActivity.RECONNECTING, viewModel.state.value.activity)

        harness.stream().value = EventsState.Unreachable(stream, Fixtures.Now, KubeFailure.Timeout, reconnecting = false)
        assertNull(viewModel.state.value.activity, "a watch that gave up waits for Retry")
    }

    @Test
    fun theHandoffKeyIsTheClusterSoANamespaceSwitchReusesRows() = runTest(dispatcher) {
        assertEquals(events().handoffKey, events(NamespaceScope.All).handoffKey)
    }

    /** The owner's report after v0.1.0: a cluster screen whose server changed its CA opens the server trust, once. */
    @Test
    fun aChangedCaOpensTheServerTrustOnceAndOffersItAfterBack() = runTest(dispatcher) {
        harness.navigator.navigate(Route.Events(harness.cluster, EventsHarness.shop))
        val viewModel = events()
        val failure = KubeFailure.TlsUntrusted()
        harness.stream().value = EventsState.Failed(failure)
        assertEquals(listOf<Route>(Route.ServerTrust(harness.cluster)), harness.navigator.drilled)

        harness.navigator.back()
        viewModel.onIntent(EventsIntent.Retry)
        assertEquals(1, harness.navigator.drilled.size)
        assertEquals(EventsPhase.Failed(failure), viewModel.state.value.phase)

        viewModel.onIntent(EventsIntent.Resolve)
        assertEquals(List<Route>(2) { Route.ServerTrust(harness.cluster) }, harness.navigator.drilled)
    }

    @Test
    fun afterDontAskAgainTheActionOpensTheSettings() = runTest(dispatcher) {
        harness.navigator.navigate(Route.Events(harness.cluster, EventsHarness.shop))
        val viewModel = events()
        val origin = ServerOrigin(ServerScheme.HTTPS, "172.30.0.11", 6443)
        harness.localNetwork.permission = LocalNetworkPermission.DENIED_PERMANENTLY
        harness.stream().value = EventsState.Failed(KubeFailure.LocalNetworkDenied(origin, LocalNetworkPermission.DENIED_PERMANENTLY))
        assertTrue(harness.navigator.drilled.isEmpty())

        viewModel.onIntent(EventsIntent.Resolve)

        assertEquals(1, harness.localNetwork.settingsOpened)
        assertEquals(listOf(harness.cluster), harness.sessions.renewed, "the live session opens again")
        assertEquals(0, harness.localNetwork.requests)
    }
}
