package io.github.johnnycube.pock8s.domain.usecase.portforward

import io.github.johnnycube.pock8s.domain.forward.PortForwardEntry
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.forward.UrlScheme
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardConnectionFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.PortForwardPort
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakePortForwardPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A port-forward is a write (spec, "Production guard rails"): none starts on a production cluster outside its write
 * window, none starts without the confirmation its tier asks for, and none outlives what it is bound to: the lock and
 * its deadline, the cluster, its session, the maximum duration; its window guards only the start. "Starts" is measured
 * at the port the gateway implements ([FakePortForwardPort.sent]); `WriteGateArchitectureTest` shows that nothing but
 * this use case reaches it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StartPortForwardTest {
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    /** Outside production and without a window: a forward that is no write is a read here. */
    private val staging = Fixtures.cluster("staging", "staging", "STG", Environment.STAGING, WritePolicy.OPEN)

    /** Production that the user set to write without a window: the other writes go without one, a forward does not. */
    private val prodOpen = Fixtures.cluster("prod-open", "prod-us", "PRU", Environment.PRODUCTION, WritePolicy.OPEN)
    private val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
    private val target = PortForwardTarget(pod, 8080)

    private inner class Harness(val scope: TestScope) {
        val time = scope.testScheduler.timeSource
        val verifier = FakeReauthProofVerifier()
        val clusters = FakeClusterRepository(listOf(prod, lab, staging, prodOpen))
        val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters = clusters)
        val window = authority.window
        val guard = authority.guard
        val sessions = FakeClusterSessions(time)
        val log = FakeActionLogStore()
        val gate = authority.writeGate(clusters, sessions, log, TestTime(), SequentialIds())
        val forwards = PortForwards(time, scope.backgroundScope.coroutineContext)
        val start = StartPortForward(gate, forwards)
        val plan = PlanWrite(clusters, guard, FakeClusterSettingsStore())
        val vault = FakeCredentialVault()
        val lock = LockApp(sessions, FakeConnectionPool(), vault, forwards, TestWriteAuthority().window, FakeTokenRefreshes())

        fun port(cluster: ClusterId = prod.id) = sessions.session(cluster).portForward

        suspend fun openWindow(cluster: ClusterId = prod.id) {
            val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(cluster))
            assertIs<OpenWriteWindow.Result.Opened>(authority.openWriteWindow(cluster, proof))
        }

        suspend fun forward(cluster: ClusterId, confirmation: Confirmation, to: PortForwardTarget = target): PortForwardStart =
            withTimeout(5.seconds) { start(cluster, to, confirmation).last() }

        fun entry(id: String): PortForwardEntry = forwards.entries.value.single { it.id == id }

        fun state(id: String): PortForwardState = entry(id).state
    }

    @Test
    fun noForwardStartsOnAProductionClusterOutsideTheWriteWindow() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        assertIs<WritePlan.NeedsWriteWindow>(h.plan(prod.id, PortForwardRequests.request(target)))
        for (confirmation in listOf(Confirmation.Implicit(), Confirmation.Sheet(held = true), Confirmation.Typed("8080"))) {
            assertEquals(PortForwardStart.RequiresWriteWindow, h.forward(prod.id, confirmation))
        }
        assertTrue(h.port().sent.isEmpty())
        assertTrue(h.log.entries.isEmpty(), "nothing was confirmed, so nothing is an action")
        assertTrue(h.forwards.entries.value.isEmpty(), "nothing was confirmed, so the tray shows nothing")
    }

    /** Decided: something short and meaningful to type on production, the port in the pod. */
    @Test
    fun onProductionTheForwardNeedsThePodsPortTyped() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.openWindow()
        val plan = assertIs<WritePlan.Ready>(h.plan(prod.id, PortForwardRequests.request(target)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, plan.tier)
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.PORT, "8080", true), plan.friction)

        for (wrong in listOf(
            Confirmation.Sheet(held = true),
            Confirmation.Typed("8081"),
            Confirmation.Typed("api-1"),
            Confirmation.Typed(""),
        )) {
            assertIs<PortForwardStart.Rejected>(h.forward(prod.id, wrong), wrong.toString())
        }
        assertTrue(h.port().sent.isEmpty())
        assertTrue(h.forwards.entries.value.isEmpty())

        val active = assertIs<PortForwardStart.Active>(h.forward(prod.id, Confirmation.Typed("8080")))
        assertEquals(target, PortForwardRequests.target(h.port().sent.single()))
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), h.log.entries.map { it.outcome })
        assertTrue(h.log.entries.all { it.verb == ActionVerb.PORT_FORWARD && it.tier == RiskTier.T3_DESTRUCTIVE_WIDE })
        assertTrue(h.log.entries.all { it.names == listOf("api-1") && it.subresource == "portforward" })
        val entry = h.entry(active.id)
        assertEquals(PortForwardState.Active(active.localPort), entry.state)
        assertEquals("http://127.0.0.1:${active.localPort}", entry.url)
        assertEquals(prod.id, entry.cluster)
    }

    @Test
    fun onALabClusterAForwardStartsWithATap() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val plan = assertIs<WritePlan.Ready>(h.plan(lab.id, PortForwardRequests.request(target)))
        assertEquals(RiskTier.T1_REVERSIBLE, plan.tier)
        val steps = withTimeout(5.seconds) { h.start(lab.id, target, Confirmation.Implicit()).toList() }
        val connecting = assertIs<PortForwardStart.Connecting>(steps.first())
        val active = assertIs<PortForwardStart.Active>(steps.last())
        assertEquals(connecting.id, active.id)
        assertEquals(1, h.port(lab.id).sent.size)
    }

    @Test
    fun aForwardThatCountsAsNoWriteStillNeedsATicket() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.clusters.save(staging.copy(profile = staging.profile.copy(execCountsAsWrite = false)))
        assertIs<PortForwardStart.Active>(h.forward(staging.id, Confirmation.Implicit()))
        assertEquals(1, h.port(staging.id).tickets.size)
        assertEquals(listOf(RiskTier.T0_READ, RiskTier.T0_READ), h.log.entries.map { it.tier })
    }

    /** Decided: on production the setting does not make a forward a read. */
    @Test
    fun onProductionAForwardIsAWriteWhateverTheSettingSays() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.clusters.save(prod.copy(profile = prod.profile.copy(execCountsAsWrite = false)))
        assertEquals(PortForwardStart.RequiresWriteWindow, h.forward(prod.id, Confirmation.Implicit()))
        h.openWindow()
        assertIs<PortForwardStart.Rejected>(h.forward(prod.id, Confirmation.Implicit()))
        assertIs<PortForwardStart.Active>(h.forward(prod.id, Confirmation.Typed("8080")))
        assertEquals(listOf(RiskTier.T3_DESTRUCTIVE_WIDE, RiskTier.T3_DESTRUCTIVE_WIDE), h.log.entries.map { it.tier })
    }

    @Test
    fun theLocalPortTheUserChoseIsTheOneConfirmedAndForwarded() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val chosen = PortForwardTarget(pod, 5432, localPort = 15432)
        val active = assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit(), chosen))
        assertEquals(15432, active.localPort)
        assertEquals(chosen, PortForwardRequests.target(h.port(lab.id).sent.single()))
    }

    @Test
    fun theTrayCountsTheConnections() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val active = assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit()))
        val forward = h.port(lab.id).opened.single()
        forward.connect()
        forward.connect()
        forward.disconnect(PortForwardConnectionFailure.PORT_NOT_LISTENING)
        runCurrent()
        val traffic =
            PortForwardTraffic(active = 1, accepted = 2, failed = 1, lastFailure = PortForwardConnectionFailure.PORT_NOT_LISTENING)
        assertEquals(PortForwardState.Active(active.localPort, traffic), h.state(active.id))
    }

    /**
     * Decided: the window guards the start only. A forward confirmed in it outlives its close, its end and the close
     * when the app leaves the screen (`closeAll`, which moves the lock epoch), and ends with the lock.
     */
    @Test
    fun aForwardOutlivesTheWindowItStartedInButNotTheLock() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.openWindow()
        val active = assertIs<PortForwardStart.Active>(h.forward(prod.id, Confirmation.Typed("8080")))
        runCurrent()
        h.window.close(prod.id)
        advanceTimeBy(WriteWindow.LAPSE_CHECK + 1.seconds)
        runCurrent()
        assertEquals(PortForwardState.Active(active.localPort), h.state(active.id), "closing the window leaves it running")
        h.window.closeAll()
        advanceTimeBy(10.minutes)
        runCurrent()
        assertEquals(PortForwardState.Active(active.localPort), h.state(active.id), "past the window's ten minutes too")
        val opened = h.port().opened.single()
        assertTrue(opened.isOpen)
        assertEquals(PortForwardStart.RequiresWriteWindow, h.forward(prod.id, Confirmation.Typed("8080")), "a new one needs a window")

        h.lock()
        runCurrent()
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.LOCKED, active.localPort), h.state(active.id))
        assertFalse(opened.isOpen)
    }

    /**
     * The lock bounds every forward, so the forwards keep its deadline themselves: on the clock that counts deep sleep,
     * where the lock's timer may pause and fire late. Coming back before the deadline cancels it.
     */
    @Test
    fun aForwardStopsAtTheLocksDeadlineEvenWhenTheLockIsLate() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.openWindow()
        val active = assertIs<PortForwardStart.Active>(h.forward(prod.id, Confirmation.Typed("8080")))
        h.window.closeAll()
        h.lock.dueAt(h.time.markNow() + 1.minutes)
        h.lock.dueAt(null)
        advanceTimeBy(5.minutes)
        runCurrent()
        assertIs<PortForwardState.Active>(h.state(active.id), "the app came back before the deadline")

        h.lock.dueAt(h.time.markNow() + 1.minutes)
        advanceTimeBy(59.seconds)
        runCurrent()
        assertIs<PortForwardState.Active>(h.state(active.id))
        advanceTimeBy(1.seconds + PortForwards.CHECK)
        runCurrent()
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.LOCKED, active.localPort), h.state(active.id))
        assertFalse(h.port().opened.single().isOpen)
    }

    /**
     * Decided: on production a forward needs an open write window whatever the cluster's write setting says. `OPEN`
     * still lets the other writes of that cluster go without one.
     */
    @Test
    fun onAProductionClusterThatWritesWithoutAWindowAForwardStillNeedsOne() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val deletePod = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf("api-1"))
        assertIs<WritePlan.Ready>(h.plan(prodOpen.id, deletePod), "OPEN still relaxes a delete")
        assertIs<WritePlan.NeedsWriteWindow>(h.plan(prodOpen.id, PortForwardRequests.request(target)))
        for (confirmation in listOf(Confirmation.Implicit(), Confirmation.Sheet(held = true), Confirmation.Typed("8080"))) {
            assertEquals(PortForwardStart.RequiresWriteWindow, h.forward(prodOpen.id, confirmation))
        }
        assertTrue(h.port(prodOpen.id).sent.isEmpty())
        assertTrue(h.log.entries.isEmpty(), "nothing was confirmed, so nothing is an action")
        assertTrue(h.forwards.entries.value.isEmpty())

        h.openWindow(prodOpen.id)
        val plan = assertIs<WritePlan.Ready>(h.plan(prodOpen.id, PortForwardRequests.request(target)))
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.PORT, "8080", true), plan.friction)
        val active = assertIs<PortForwardStart.Active>(h.forward(prodOpen.id, Confirmation.Typed("8080")))
        assertEquals(target, PortForwardRequests.target(h.port(prodOpen.id).sent.single()))
        h.window.close(prodOpen.id)
        advanceTimeBy(WriteWindow.LAPSE_CHECK + 1.seconds)
        runCurrent()
        assertEquals(PortForwardState.Active(active.localPort), h.state(active.id))
    }

    /**
     * A lab forward is what the foreground service is for: it outlives the trip to another app, which moves the lock
     * epoch, and ends with the lock, on every cluster.
     */
    @Test
    fun aLabForwardSurvivesTheBackgroundButNotTheLock() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val labForward = assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit()))
        val stagingForward = assertIs<PortForwardStart.Active>(h.forward(staging.id, Confirmation.Implicit()))
        runCurrent()
        h.window.closeAll()
        advanceTimeBy(5.minutes)
        runCurrent()
        assertIs<PortForwardState.Active>(h.state(labForward.id))
        assertIs<PortForwardState.Active>(h.state(stagingForward.id))

        h.lock()
        runCurrent()
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.LOCKED, labForward.localPort), h.state(labForward.id))
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.LOCKED, stagingForward.localPort), h.state(stagingForward.id))
        assertTrue(h.port(lab.id).opened.none { it.isOpen })
        assertTrue(h.port(staging.id).opened.none { it.isOpen })
    }

    @Test
    fun aForwardEndsAfterTheMaximumDuration() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val active = assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit()))
        assertEquals(h.entry(active.id).since + PortForwardLimits.maxDuration, h.entry(active.id).endsBy)
        advanceTimeBy(PortForwardLimits.maxDuration - 1.seconds)
        runCurrent()
        assertIs<PortForwardState.Active>(h.state(active.id))
        advanceTimeBy(1.seconds + PortForwards.CHECK)
        runCurrent()
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.MAX_DURATION, active.localPort), h.state(active.id))
        assertFalse(h.port(lab.id).opened.single().isOpen)
    }

    @Test
    fun stopAndDismissFromTheTray() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val active = assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit()))
        DismissPortForward(h.forwards)(active.id)
        assertIs<PortForwardState.Active>(h.state(active.id), "a running forward is not dismissed")
        StopPortForward(h.forwards)(active.id)
        runCurrent()
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.USER, active.localPort), h.state(active.id))
        assertFalse(h.port(lab.id).opened.single().isOpen)
        // A second stop, or the lock after it, does not change why it ended.
        h.lock()
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.USER, active.localPort), h.state(active.id))
        DismissPortForward(h.forwards)(active.id)
        assertTrue(ObservePortForwards(h.forwards)().value.isEmpty())
    }

    @Test
    fun aForwardThatEndsByItselfSaysWhy() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val first = assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit()))
        val second = assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit()))
        h.port(lab.id).opened[0].fail(PortForwardFailure.PodNotRunning)
        h.port(lab.id).opened[1].sessionClosed()
        runCurrent()
        assertEquals(PortForwardState.Failed(PortForwardFailure.PodNotRunning), h.state(first.id))
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.SESSION_CLOSED, second.localPort), h.state(second.id))
    }

    /** The channel found another server than the confirmed one; the forward says so, the log too. */
    @Test
    fun aServerThatChangedIsItsOwnFailureAndLogged() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.port(lab.id).refusal = { PortForwardFailure.ServerChanged }
        assertEquals(PortForwardStart.Failed(PortForwardFailure.ServerChanged), h.forward(lab.id, Confirmation.Implicit()))
        assertEquals(listOf("STARTED" to null, "REFUSED" to "SERVER_CHANGED"), h.log.entries.map { it.outcome.name to it.detail })
        assertEquals(listOf(PortForwardState.Failed(PortForwardFailure.ServerChanged)), h.forwards.entries.value.map { it.state })
    }

    @Test
    fun theServersRefusalIsAFailureAndLogged() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val forbidden = KubeFailure.Forbidden(AccessQuery("create", GroupKind.CORE_GROUP, "pods", "portforward", "api-1"), "shop")
        val refusals = listOf(PortForwardFailure.Kube(forbidden), PortForwardFailure.PodNotRunning, PortForwardFailure.LocalPortInUse(8080))
        for (refusal in refusals) {
            h.port(lab.id).refusal = { refusal }
            assertEquals(PortForwardStart.Failed(refusal), h.forward(lab.id, Confirmation.Implicit()))
        }
        assertEquals(
            listOf(
                "STARTED" to null,
                "FAILED" to "FORBIDDEN",
                "STARTED" to null,
                "FAILED" to "POD_NOT_RUNNING",
                "STARTED" to null,
                "FAILED" to "LOCAL_PORT_IN_USE",
            ),
            h.log.entries.map { it.outcome.name to it.detail },
        )
        assertEquals(refusals.map { PortForwardState.Failed(it) }, h.forwards.entries.value.map { it.state })
        assertTrue(h.forwards.entries.value.none { it.running })
    }

    @Test
    fun atMostFiveForwardsRunAtOnce() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val started = (1..PortForwardLimits.MAX_RUNNING).map {
            assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit()))
        }
        assertEquals(PortForwardStart.Failed(PortForwardFailure.TooManyForwards), h.forward(lab.id, Confirmation.Implicit()))
        assertEquals(PortForwardLimits.MAX_RUNNING, h.port(lab.id).sent.size)
        assertEquals(PortForwardLimits.MAX_RUNNING * 2, h.log.entries.size, "the refused one was neither confirmed nor logged")
        StopPortForward(h.forwards)(started.first().id)
        assertIs<PortForwardStart.Active>(h.forward(lab.id, Confirmation.Implicit()))
    }

    @Test
    fun aLockBetweenTheConfirmationAndTheSendStartsNothing() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val last = withTimeout(5.seconds) {
            h.start(lab.id, target, Confirmation.Implicit())
                .onEach { if (it is PortForwardStart.Connecting) h.window.closeAll() }
                .last()
        }
        assertEquals(PortForwardStart.Refused(Redemption.Reason.CANCELLED), last)
        assertTrue(h.port(lab.id).sent.isEmpty())
        assertEquals(listOf(ActionOutcome.REFUSED), h.log.entries.map { it.outcome })
        assertTrue(h.forwards.entries.value.isEmpty())
    }

    /** The screen may leave while the port opens: the registry takes the forward over, so it runs where Stop reaches it. */
    @Test
    fun aScreenThatLeavesWhileTheForwardOpensLeavesItInTheTray() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val slow = SlowPort()
        h.port(lab.id).delegate = slow
        val collecting = backgroundScope.launch { h.start(lab.id, target, Confirmation.Implicit()).collect {} }
        withTimeout(5.seconds) { slow.entered.await() }
        collecting.cancel()
        runCurrent()
        val id = h.forwards.entries.value.single().id
        assertEquals(PortForwardState.Connecting, h.state(id))
        slow.release.complete(Unit)
        runCurrent()
        assertIs<PortForwardState.Active>(h.state(id))
        StopPortForward(h.forwards)(id)
        assertFalse(slow.real.opened.single().isOpen)
    }

    @Test
    fun aForwardStoppedBeforeItListensClosesWhenItDoes() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val slow = SlowPort()
        h.port(lab.id).delegate = slow
        val result = backgroundScope.launch { h.start(lab.id, target, Confirmation.Implicit()).collect {} }
        withTimeout(5.seconds) { slow.entered.await() }
        val id = h.forwards.entries.value.single().id
        h.lock()
        slow.release.complete(Unit)
        runCurrent()
        assertFalse(slow.real.opened.single().isOpen)
        assertEquals(PortForwardStopReason.LOCKED, assertIs<PortForwardState.Stopped>(h.state(id)).reason)
        assertTrue(h.forwards.entries.value.none { it.running })
        result.cancel()
    }

    @Test
    fun anUnknownClusterStartsNothing() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val gone = ClusterId("gone")
        val failed = assertIs<PortForwardStart.Failed>(h.forward(gone, Confirmation.Implicit()))
        assertEquals(PortForwardFailure.Kube(KubeFailure.UnknownCluster(gone)), failed.failure)
        assertNull(h.forwards.entries.value.firstOrNull { it.running })
    }

    @Test
    fun theUrlSaysHttpsForATlsPort() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val active = withTimeout(5.seconds) {
            h.start(lab.id, target, Confirmation.Implicit(), scheme = UrlScheme.HTTPS).first { it is PortForwardStart.Active }
        }
        val id = assertIs<PortForwardStart.Active>(active).id
        assertEquals("https://127.0.0.1:${active.localPort}", h.entry(id).url)
    }

    /** A port that waits inside `open` until the test lets it go on, then opens on [real]. */
    private class SlowPort : PortForwardPort {
        val real = FakePortForwardPort()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        override suspend fun open(ticket: WriteTicket, scope: CoroutineScope): PortForwardOpening {
            entered.complete(Unit)
            release.await()
            return real.open(ticket, scope)
        }
    }
}
