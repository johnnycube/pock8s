package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardConnectionFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardHandle
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.RemoveCluster
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardChoices
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import io.github.johnnycube.pock8s.domain.usecase.portforward.ResolvePortForwardChoices
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A port-forward of the demo, through the app's own steps: the write window, the typed port, `StartPortForward` and the registry of
 * forwards. The listeners are in memory, so the limits run on the test's time; the system's own has DemoForwardLoopbackTest.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DemoForwardTest {
    private val target = PortForwardTarget(HEALTHY_API_POD, 9000)
    private val request = PortForwardRequests.request(target)

    private suspend fun DemoKit.active(target: PortForwardTarget): PortForwardStart.Active =
        assertIs<PortForwardStart.Active>(forward(target), "$target")

    private fun DemoKit.state(of: PortForwardStart.Active): PortForwardState = forwards.entries.value.single { it.id == of.id }.state

    private suspend fun DemoKit.page(): String = listeners.last().let { it.connect().apply { send(it.request()) } }.receivedToTheEnd()

    /** What a browser asks the listener for. */
    private fun MemoryListener.request() = "GET / HTTP/1.1\r\nHost: localhost:$port\r\n\r\n"

    private suspend fun TestScope.kit() = DemoKit(this).apply { openWindow() }

    private suspend fun DemoKit.open(ticket: WriteTicket, scope: CoroutineScope) = session().portForward.open(ticket, scope)

    private suspend fun DemoKit.opened(scope: CoroutineScope): PortForwardHandle =
        assertIs<PortForwardOpening.Opened>(open(authority.ticket(ClusterId.DEMO, request), scope)).handle

    private fun TestScope.screen() = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))

    private fun failed(failure: KubeFailure) = PortForwardOpening.Failed(PortForwardFailure.Kube(failure))

    // What answers.

    /** From the start screen's own choice of ports, for every service and pod; and none of them looks like HTTPS to the app. */
    @Test
    fun everyPortTheAppOffersAnswersWithThePageOfItsPod() = runTest {
        val kit = kit()
        val choices = ResolvePortForwardChoices(kit.sessions)
        val session = kit.session()
        val from = listOf(GroupKind.SERVICE, GroupKind.POD).flatMap { kind -> session.table(kind).rows.map { it.ref } }
        val seen = mutableMapOf<String, String>()
        for (ref in from) {
            val ready = when (val found = choices(ClusterId.DEMO, ref)) {
                is PortForwardChoices.Ready -> found
                is PortForwardChoices.Failed -> {
                    seen[ref.name] = "${found.reason}"
                    continue
                }
            }
            for (port in ready.ports) {
                assertTrue(port.forwardable && !port.tls, "$port")
                val started = kit.active(PortForwardTarget(ready.pod, checkNotNull(port.podPort)))
                val text = kit.page()
                val said = "<p>Pod ${ready.pod.name}, port ${port.podPort}</p>" in text
                testScheduler.runCurrent()
                val traffic = assertIs<PortForwardState.Active>(kit.state(started)).traffic
                seen["${ref.name} ${port.podPort}"] = when {
                    said -> "page".also { assertEquals(PortForwardTraffic(accepted = 1), traffic) }
                    else -> "${traffic.lastFailure}".also { assertEquals("" to 1L, text to traffic.accepted) }
                }
                kit.forwards.stop(started.id)
            }
        }
        val web = listOf("web", "web-6c9d8b7f54-4kq7x", "web-6c9d8b7f54-j8d2p", "web-6c9d8b7f54-zw5hn").map { "$it 8080" }
        val api = listOf("api 8080", "${HEALTHY_API_POD.name} 9000", "${HEALTHY_API_POD.name} 8080", "${CRASHING_POD.name} 8080")
        val dns = listOf("cluster-dns", "cluster-dns-5d78c9869d-k6s8r", "cluster-dns-5d78c9869d-vtz4m").map { "$it 5353" }
        val expected = (web + api).associateWith { "page" } + dns.associateWith { "null" } +
            mapOf("kubernetes" to "NoSelector", "${CRASHING_POD.name} 9000" to "PORT_NOT_LISTENING")
        assertEquals(expected.toSortedMap(), seen.toSortedMap())
        assertTrue(kit.log.entries.isEmpty(), "nothing of it is logged")
    }

    @Test
    fun aPortNobodyDeclaresListensAndSaysThatNothingIsBehindIt() = runTest {
        val kit = kit()
        val started = kit.active(PortForwardTarget(HEALTHY_API_POD, 5432, localPort = 15_432))
        assertEquals(15_432, started.localPort)
        repeat(2) { assertEquals("", kit.page()) }
        testScheduler.runCurrent()
        val traffic = PortForwardTraffic(accepted = 2, failed = 2, lastFailure = PortForwardConnectionFailure.PORT_NOT_LISTENING)
        assertEquals(PortForwardState.Active(15_432, traffic), kit.state(started))
    }

    @Test
    fun aPodThatStartsOrIsGoneGetsNoListener() = runTest {
        val kit = kit()
        val gone = HEALTHY_API_POD.copy(name = "gone")
        val missing = PortForwardStart.Failed(PortForwardFailure.Kube(KubeFailure.NotFound(gone)))
        assertEquals(missing, kit.forward(target.copy(pod = gone)))
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(3))
        val pods = kit.session().table(GroupKind.POD, SHOP, Selectors(labels = "app=api")).rows.map { it.ref }
        val starting = pods.single { it !in setOf(HEALTHY_API_POD, CRASHING_POD) }
        assertEquals(PortForwardStart.Failed(PortForwardFailure.PodNotRunning), kit.forward(target.copy(pod = starting)))
        assertTrue(kit.listeners.opened.isEmpty())
        testScheduler.advanceTimeBy(5.seconds)
        kit.active(target.copy(pod = starting))
        assertTrue(starting.name in kit.page())
    }

    @Test
    fun aPodThatGoesEndsTheForwardAtTheNextConnection() = runTest {
        val kit = kit()
        val started = kit.active(target)
        assertTrue(HEALTHY_API_POD.name in kit.page())
        kit.act(HEALTHY_API_POD, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND))
        assertEquals("", kit.page())
        testScheduler.runCurrent()
        val failure = PortForwardFailure.Kube(KubeFailure.NotFound(HEALTHY_API_POD))
        assertEquals(PortForwardState.Failed(failure), kit.state(started))
        assertTrue(kit.listeners.last().isClosed)
    }

    // What it needs to start.

    @Test
    fun itNeedsTheWindowAndTheTypedPort() = runTest {
        val kit = DemoKit(this)
        val start = StartPortForward(kit.gate, kit.forwards)
        assertEquals(PortForwardStart.RequiresWriteWindow, start(ClusterId.DEMO, target, Confirmation.Typed("9000")).last())
        kit.openWindow()
        for (confirmation in listOf(Confirmation.Implicit(), Confirmation.Sheet(held = true), Confirmation.Typed("8080"))) {
            assertIs<PortForwardStart.Rejected>(start(ClusterId.DEMO, target, confirmation).last(), "$confirmation")
        }
        assertTrue(kit.listeners.opened.isEmpty())
        assertIs<PortForwardStart.Active>(start(ClusterId.DEMO, target, Confirmation.Typed("9000")).last())
    }

    @Test
    fun aTicketIsTakenOnceAndOnlyFromTheAppsGuardForThisCluster() = runTest {
        val kit = kit()
        val used = kit.authority.ticket(ClusterId.DEMO, request)
        assertIs<PortForwardOpening.Opened>(kit.open(used, backgroundScope))
        assertEquals(PortForwardOpening.TicketRefused, kit.open(used, backgroundScope))
        val strangers = TestWriteAuthority(kit.time, clusters = kit.clusters).ticket(ClusterId.DEMO, request)
        assertEquals(PortForwardOpening.TicketRefused, kit.open(strangers, backgroundScope))
        kit.clusters.save(kit.row.copy(profile = Fixtures.cluster("other").profile))
        val others = kit.authority.ticket(ClusterId("other"), request)
        assertEquals(PortForwardOpening.TicketRefused, kit.open(others, backgroundScope))
        val late = kit.authority.ticket(ClusterId.DEMO, request)
        testScheduler.advanceTimeBy(1.minutes)
        assertEquals(PortForwardOpening.TicketRefused, kit.open(late, backgroundScope))
        val delete = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf(HEALTHY_API_POD.name))
        val unsupported = PortForwardOpening.Failed(PortForwardFailure.Unsupported)
        assertEquals(unsupported, kit.open(kit.authority.ticket(ClusterId.DEMO, delete), backgroundScope))
        assertEquals(1, kit.listeners.opened.size)
    }

    /** The window closes after the ticket was taken: the port reads the pod in between, and asks again right before it listens. */
    @Test
    fun aConfirmationThatLapsesBeforeThePortListensStartsNothing() = runTest {
        val kit = kit()
        val session = kit.session()
        val ticket = kit.authority.ticket(ClusterId.DEMO, request)
        kit.clock.atNextReading = { kit.authority.window.closeAll() }
        assertEquals(PortForwardOpening.Lapsed, session.portForward.open(ticket, backgroundScope))
        assertTrue(kit.listeners.opened.isEmpty())
    }

    @Test
    fun aClosedSessionOrAnEndedScopeStartsNothing() = runTest {
        val kit = kit()
        val session = kit.session()
        val left = screen().also { it.cancel() }
        assertEquals(failed(KubeFailure.SessionClosed), kit.open(kit.authority.ticket(ClusterId.DEMO, request), left))
        kit.sessions.disposeAll()
        val ticket = kit.authority.ticket(ClusterId.DEMO, request)
        assertEquals(failed(KubeFailure.SessionClosed), session.portForward.open(ticket, backgroundScope))
        assertTrue(kit.listeners.opened.isEmpty())
    }

    /** Whoever leaves in the very moment the port begins to listen leaves no listener behind. */
    @Test
    fun aCancelWhileThePortBeginsToListenClosesIt() = runTest {
        val kit = kit()
        val session = kit.session()
        val ticket = kit.authority.ticket(ClusterId.DEMO, request)
        val scope = screen()
        val caller = launch(start = CoroutineStart.LAZY) { session.portForward.open(ticket, scope) }
        kit.listeners.atListening = { caller.cancel() }
        caller.join()
        assertTrue(caller.isCancelled && kit.listeners.last().isClosed)

        kit.listeners.atListening = { scope.cancel() }
        val ended = kit.opened(scope)
        assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.USER), ended.awaitEnd())
        assertTrue(kit.listeners.opened.size == 2 && kit.listeners.last().isClosed)
    }

    @Test
    fun aPortThatCannotBeHadStartsNothing() = runTest {
        val kit = kit()
        val chosen = target.copy(localPort = 8080)
        kit.listeners.refusal = LoopbackListeners.Listening.PortInUse
        assertEquals(PortForwardStart.Failed(PortForwardFailure.LocalPortInUse(8080)), kit.forward(chosen))
        kit.listeners.refusal = LoopbackListeners.Listening.Unavailable
        assertEquals(PortForwardStart.Failed(PortForwardFailure.LocalPortUnavailable(8080)), kit.forward(chosen))
        assertTrue(kit.log.entries.isEmpty())
    }

    // What ends it.

    /** The ticket's session is asked for every connection; the write window guards the start alone. */
    @Test
    fun aLockBetweenTwoConnectionsEndsTheForwardAndAClosedWindowDoesNot() = runTest {
        val kit = kit()
        val forward = kit.opened(backgroundScope)
        assertTrue(HEALTHY_API_POD.name in kit.page())
        kit.authority.window.close(ClusterId.DEMO)
        testScheduler.advanceTimeBy(1.minutes)
        assertTrue(HEALTHY_API_POD.name in kit.page(), "the window and the ticket's seconds are over")
        // Of the lock only what the ticket sees: here nobody stops the forward but itself.
        kit.authority.lockApp()
        assertEquals("", kit.page())
        assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.LOCKED), forward.awaitEnd())
        assertTrue(kit.listeners.last().isClosed)
    }

    /** Each through the app's own step, with one connection open that has not said anything yet. */
    @Test
    fun stopTheLockTheRemovalAndTheSessionEndItWithItsConnections() = runTest {
        suspend fun ends(reason: PortForwardStopReason, step: suspend DemoKit.(PortForwardStart.Active) -> Unit) {
            val kit = kit()
            val started = kit.active(target)
            val open = kit.listeners.last().connect()
            testScheduler.runCurrent()
            assertEquals(PortForwardTraffic(active = 1, accepted = 1), assertIs<PortForwardState.Active>(kit.state(started)).traffic)
            kit.step(started)
            testScheduler.runCurrent()
            assertEquals(PortForwardState.Stopped(reason, started.localPort), kit.state(started))
            assertTrue(kit.listeners.last().isClosed && open.isClosed, "$reason")
            assertEquals("", open.receivedToTheEnd())
        }
        ends(PortForwardStopReason.USER) { forwards.stop(it.id) }
        ends(PortForwardStopReason.LOCKED) {
            LockApp(sessions, FakeConnectionPool(), vault, forwards, authority.window, FakeTokenRefreshes())()
        }
        ends(PortForwardStopReason.CLUSTER_REMOVED) {
            val store = ClusterStore(clusters, FakeIdentityRepository(), FakeIdentityConsentStore(), vault)
            val log = FakeSecurityLog()
            RemoveCluster(clusters, store, sessions, FakeNavigationStateStore(), FakeOidcLogin(), clock, log, forwards, authority.window)
                .invoke(ClusterId.DEMO).value()
        }
        ends(PortForwardStopReason.SESSION_CLOSED) { sessions.disposeAll() }
    }

    @Test
    fun itEndsAfterThirtyMinutesAtTheLatest() = runTest {
        val kit = kit()
        val started = kit.active(target)
        testScheduler.advanceTimeBy(29.minutes)
        assertTrue(HEALTHY_API_POD.name in kit.page())
        testScheduler.advanceTimeBy(1.minutes + 1.seconds)
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.MAX_DURATION, started.localPort), kit.state(started))
        assertTrue(kit.listeners.last().isClosed)
    }

    @Test
    fun aListenerThatBreaksEndsIt() = runTest {
        val kit = kit()
        val forward = kit.opened(backgroundScope)
        kit.listeners.last().breakDown()
        val lost = PortForwardEnd.Failed(PortForwardFailure.LocalPortUnavailable(forward.localPort))
        assertEquals(lost, forward.awaitEnd())
        forward.close()
        assertEquals(lost, forward.awaitEnd(), "the first end stays")
        assertTrue(kit.listeners.last().isClosed)
    }

    // Its limits.

    @Test
    fun aConnectionThatDoesNotAskIsClosed() = runTest {
        val kit = kit()
        kit.active(target)
        val listener = kit.listeners.last()
        suspend fun closedAfter(connection: MemoryConnection): Long {
            val from = testScheduler.currentTime
            assertEquals("", connection.receivedToTheEnd())
            return testScheduler.currentTime - from
        }
        assertEquals(5_000, closedAfter(listener.connect()), "nothing is sent")
        assertEquals(5_000, closedAfter(listener.connect().apply { send(listener.request().dropLast(1)) }), "the head has no end")
        assertEquals(10_000, closedAfter(listener.connect(stalls = true).apply { send(listener.request()) }), "the answer is not taken")
        assertEquals(0, closedAfter(listener.connect().apply { send("GET / HTTP/1.1\r\nX: ${"a".repeat(9000)}") }), "too long")
        assertEquals(0, closedAfter(listener.connect().apply { send("POST / HTTP/1.1\r\n\r\n") }), "no GET")
        assertEquals(0, closedAfter(listener.connect().apply { sendEnd() }), "the other side has gone")
        assertTrue(HEALTHY_API_POD.name in kit.page())
    }

    @Test
    fun sixteenConnectionsAreOpenAtOnceAndTheNextOneWaits() = runTest {
        val kit = kit()
        val forward = kit.opened(backgroundScope)
        val listener = kit.listeners.last()
        val open = List(PortForwardLimits.MAX_CONNECTIONS) { listener.connect() }
        val next = listener.connect().apply { send(listener.request()) }
        testScheduler.runCurrent()
        assertEquals(PortForwardTraffic(active = 16, accepted = 16), forward.traffic.value)
        assertFalse(next.isClosed)
        val page = async { next.receivedToTheEnd() }
        open.first().sendEnd()
        assertTrue(HEALTHY_API_POD.name in page.await())
        testScheduler.runCurrent()
        assertEquals(PortForwardTraffic(active = 15, accepted = 17), forward.traffic.value)
    }
}
