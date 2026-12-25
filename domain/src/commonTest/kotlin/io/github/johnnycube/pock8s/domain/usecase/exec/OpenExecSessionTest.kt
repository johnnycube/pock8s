package io.github.johnnycube.pock8s.domain.usecase.exec

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecSpec
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * An exec is a write (spec, "Production guard rails"): no shell opens on a production cluster outside its write window,
 * none opens without the confirmation its tier asks for, and none outlives the window or the lock epoch it was opened in.
 * "Opens" is measured at the port the gateway implements ([io.github.johnnycube.pock8s.domain.testing.FakeExecPort.sent]),
 * and `WriteGateArchitectureTest` shows that nothing but this use case reaches it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenExecSessionTest {
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    /** Production that the user set to write without a window: the other writes go without one, a shell does not. */
    private val prodOpen = Fixtures.cluster("prod-open", "prod-us", "PRU", Environment.PRODUCTION, WritePolicy.OPEN)
    private val target = ExecTarget(ObjectRef(GroupKind.POD, "shop", "api-1"), "api")
    private val size = TerminalSize(80, 24)

    private inner class Harness(val scope: TestScope) {
        val time = scope.testScheduler.timeSource
        val verifier = FakeReauthProofVerifier()
        val clusters = FakeClusterRepository(listOf(prod, lab, prodOpen))
        val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters = clusters)
        val window = authority.window
        val guard = authority.guard
        val sessions = FakeClusterSessions(time)
        val log = FakeActionLogStore()
        val gate = authority.writeGate(clusters, sessions, log, TestTime(), SequentialIds())
        val open = OpenExecSession(gate)
        val plan = PlanWrite(clusters, guard, FakeClusterSettingsStore())

        /** The shell's own scope, as the screen's ViewModel holds it. */
        val shellScope = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext[Job]))

        fun port(cluster: ClusterId = prod.id) = sessions.session(cluster).exec

        suspend fun openWindow(cluster: ClusterId = prod.id) {
            val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(cluster))
            assertIs<OpenWriteWindow.Result.Opened>(authority.openWriteWindow(cluster, proof))
        }

        suspend fun shell(cluster: ClusterId, confirmation: Confirmation): ExecProgress =
            withTimeout(5.seconds) { open(cluster, target, size, confirmation, shellScope).last() }
    }

    @Test
    fun noShellOpensOnAProductionClusterOutsideTheWriteWindow() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        assertIs<WritePlan.NeedsWriteWindow>(h.plan(prod.id, ExecRequests.request(target)))
        for (confirmation in listOf(Confirmation.Implicit(), Confirmation.Sheet(held = true), Confirmation.Typed("api"))) {
            assertEquals(ExecProgress.RequiresWriteWindow, h.shell(prod.id, confirmation))
        }
        assertTrue(h.port().sent.isEmpty())
        assertTrue(h.log.entries.isEmpty(), "nothing was confirmed, so nothing is an action")
    }

    /**
     * Decided: on production a shell needs an open write window whatever the cluster's write setting says. `OPEN` still
     * lets the other writes of that cluster go without one.
     */
    @Test
    fun onAProductionClusterThatWritesWithoutAWindowAShellStillNeedsOne() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val deletePod = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf("api-1"))
        assertIs<WritePlan.Ready>(h.plan(prodOpen.id, deletePod), "OPEN still relaxes a delete")
        assertIs<WritePlan.NeedsWriteWindow>(h.plan(prodOpen.id, ExecRequests.request(target)))
        for (confirmation in listOf(Confirmation.Implicit(), Confirmation.Sheet(held = true), Confirmation.Typed("api"))) {
            assertEquals(ExecProgress.RequiresWriteWindow, h.shell(prodOpen.id, confirmation))
        }
        assertTrue(h.port(prodOpen.id).sent.isEmpty())
        assertTrue(h.log.entries.isEmpty(), "nothing was confirmed, so nothing is an action")

        h.openWindow(prodOpen.id)
        val plan = assertIs<WritePlan.Ready>(h.plan(prodOpen.id, ExecRequests.request(target)))
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, "api", true), plan.friction)
        val shell = assertIs<ExecProgress.Running>(h.shell(prodOpen.id, Confirmation.Typed("api"))).connection
        assertEquals(target, ExecRequests.target(h.port(prodOpen.id).sent.single()))

        // Bound to that window like any shell on production.
        h.window.close(prodOpen.id)
        assertEquals(ExecEnd.Closed(ExecCloseReason.WINDOW_CLOSED), withTimeout(5.seconds) { shell.awaitEnd() })
    }

    @Test
    fun onProductionTheShellNeedsTheContainersNameTyped() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.openWindow()
        val plan = assertIs<WritePlan.Ready>(h.plan(prod.id, ExecRequests.request(target)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, plan.tier)
        // The container, not the generated pod name.
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, "api", true), plan.friction)

        assertIs<ExecProgress.Rejected>(h.shell(prod.id, Confirmation.Sheet(held = true)))
        for (wrong in listOf("api-1", "ap", "API", "")) {
            assertIs<ExecProgress.Rejected>(h.shell(prod.id, Confirmation.Typed(wrong)), wrong)
        }
        assertTrue(h.port().sent.isEmpty())

        assertIs<ExecProgress.Running>(h.shell(prod.id, Confirmation.Typed("api")))
        val request = h.port().sent.single()
        assertEquals(ExecSpec("api", ExecRequests.SHELL), ExecRequests.spec(request))
        assertEquals(target, ExecRequests.target(request))
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), h.log.entries.map { it.outcome })
        assertTrue(h.log.entries.all { it.verb == ActionVerb.EXEC && it.tier == RiskTier.T3_DESTRUCTIVE_WIDE })
        assertTrue(h.log.entries.all { it.names == listOf("api-1") && it.subresource == "exec" })
        assertEquals(size, h.port().opened.single().resizes.value.single(), "the first size goes with the open")
    }

    @Test
    fun onALabClusterTheShellOpensWithoutASheet() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val plan = assertIs<WritePlan.Ready>(h.plan(lab.id, ExecRequests.request(target)))
        assertEquals(RiskTier.T1_REVERSIBLE, plan.tier)
        assertEquals(Friction.UndoSnackbar, plan.friction)
        val progress = h.open(lab.id, target, size, Confirmation.Implicit(), h.shellScope).toList()
        assertEquals(ExecProgress.Connecting, progress.first())
        assertIs<ExecProgress.Running>(progress.last())
        assertEquals(1, h.port(lab.id).sent.size)
    }

    /** A lab cluster behind a window, as every import starts: the setting that exec is no write applies there. */
    @Test
    fun execThatCountsAsNoWriteStillNeedsATicket() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.clusters.save(prod.copy(profile = prod.profile.copy(environment = Environment.LAB, execCountsAsWrite = false)))
        assertIs<ExecProgress.Running>(h.shell(prod.id, Confirmation.Implicit()))
        assertEquals(1, h.port().sent.size)
        assertEquals(1, h.port().tickets.size)
        assertEquals(listOf(RiskTier.T0_READ, RiskTier.T0_READ), h.log.entries.map { it.tier })
    }

    /** Decided: on production the setting relaxes nothing, the window and the typed container stay. */
    @Test
    fun onProductionTheSettingThatExecIsNoWriteRelaxesNothing() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.clusters.save(prod.copy(profile = prod.profile.copy(execCountsAsWrite = false)))
        assertIs<WritePlan.NeedsWriteWindow>(h.plan(prod.id, ExecRequests.request(target)))
        assertEquals(ExecProgress.RequiresWriteWindow, h.shell(prod.id, Confirmation.Implicit()))
        assertTrue(h.port().sent.isEmpty())

        h.openWindow()
        val plan = assertIs<WritePlan.Ready>(h.plan(prod.id, ExecRequests.request(target)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, plan.tier)
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, "api", true), plan.friction)
        assertIs<ExecProgress.Rejected>(h.shell(prod.id, Confirmation.Implicit()))
        assertTrue(h.port().sent.isEmpty())
        assertIs<ExecProgress.Running>(h.shell(prod.id, Confirmation.Typed("api")))
        assertEquals(listOf(RiskTier.T3_DESTRUCTIVE_WIDE, RiskTier.T3_DESTRUCTIVE_WIDE), h.log.entries.map { it.tier })
    }

    /** The same setting on a lab cluster with no window: T0, as before the decision. */
    @Test
    fun onALabClusterTheSettingMakesTheShellARead() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.clusters.save(lab.copy(profile = lab.profile.copy(execCountsAsWrite = false)))
        val plan = assertIs<WritePlan.Ready>(h.plan(lab.id, ExecRequests.request(target)))
        assertEquals(RiskTier.T0_READ, plan.tier)
        assertEquals(Friction.None, plan.friction)
        assertIs<ExecProgress.Running>(h.shell(lab.id, Confirmation.Implicit()))
    }

    @Test
    fun outputInputResizeAndTheExitCodePassThrough() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val running = assertIs<ExecProgress.Running>(h.shell(lab.id, Confirmation.Implicit()))
        val process = h.port(lab.id).opened.single()
        val shell = running.connection
        process.print("$ ")
        running.connection.write("ls\r".encodeToByteArray())
        shell.resize(TerminalSize(120, 40))
        process.exit(3)
        assertEquals("$ ", shell.output.toList().joinToString("") { it.decodeToString() })
        assertEquals(ExecEnd.Exited(3), shell.awaitEnd())
        assertEquals("ls\r", process.input)
        assertEquals(listOf(size, TerminalSize(120, 40)), process.resizes.value)
    }

    @Test
    fun theShellEndsWhenItsWriteWindowCloses() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.openWindow()
        val shell = assertIs<ExecProgress.Running>(h.shell(prod.id, Confirmation.Typed("api"))).connection
        runCurrent()
        assertTrue(h.port().opened.single().isOpen)
        h.window.close(prod.id)
        assertEquals(ExecEnd.Closed(ExecCloseReason.WINDOW_CLOSED), withTimeout(5.seconds) { shell.awaitEnd() })
        assertFalse(h.port().opened.single().isOpen)
    }

    @Test
    fun theShellEndsWhenItsWriteWindowRunsOut() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.openWindow()
        val shell = assertIs<ExecProgress.Running>(h.shell(prod.id, Confirmation.Typed("api"))).connection
        advanceTimeBy(9.minutes)
        runCurrent()
        assertTrue(h.port().opened.single().isOpen, "the window is still open")
        advanceTimeBy(1.minutes + WriteWindow.LAPSE_CHECK)
        runCurrent()
        assertEquals(ExecEnd.Closed(ExecCloseReason.WINDOW_CLOSED), withTimeout(5.seconds) { shell.awaitEnd() })
    }

    @Test
    fun theShellEndsWhenTheAppLocksOrGoesToTheBackground() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        // A lab cluster has no window; the lock epoch alone ends the shell, so no exec runs in the background.
        val shell = assertIs<ExecProgress.Running>(h.shell(lab.id, Confirmation.Implicit())).connection
        runCurrent()
        h.window.closeAll()
        assertEquals(ExecEnd.Closed(ExecCloseReason.LOCKED), withTimeout(5.seconds) { shell.awaitEnd() })
        assertFalse(h.port(lab.id).opened.single().isOpen)
    }

    @Test
    fun theShellEndsWithItsScope() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val shell = assertIs<ExecProgress.Running>(h.shell(lab.id, Confirmation.Implicit())).connection
        h.shellScope.cancel()
        runCurrent()
        assertFalse(h.port(lab.id).opened.single().isOpen)
        assertEquals(ExecEnd.Closed(ExecCloseReason.USER), withTimeout(5.seconds) { shell.awaitEnd() })
    }

    @Test
    fun anExitBeforeALockStaysAnExit() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val shell = assertIs<ExecProgress.Running>(h.shell(lab.id, Confirmation.Implicit())).connection
        h.port(lab.id).opened.single().exit(0)
        runCurrent()
        h.window.closeAll()
        shell.close()
        assertEquals(ExecEnd.Exited(0), shell.awaitEnd())
    }

    @Test
    fun aLockBetweenTheConfirmationAndTheOpenOpensNothing() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val last = withTimeout(5.seconds) {
            h.open(lab.id, target, size, Confirmation.Implicit(), h.shellScope)
                .onEach { if (it == ExecProgress.Connecting) h.window.closeAll() }
                .last()
        }
        assertEquals(ExecProgress.Refused(Redemption.Reason.CANCELLED), last)
        assertTrue(h.port(lab.id).sent.isEmpty())
        assertEquals(listOf(ActionOutcome.REFUSED), h.log.entries.map { it.outcome })
    }

    /** The channel found another server than the confirmed one; the shell says so, the log too. */
    @Test
    fun aServerThatChangedIsItsOwnFailureAndLogged() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.port(lab.id).refusal = { ExecFailure.ServerChanged }
        assertEquals(ExecProgress.Failed(ExecFailure.ServerChanged), h.shell(lab.id, Confirmation.Implicit()))
        assertEquals(listOf("STARTED" to null, "REFUSED" to "SERVER_CHANGED"), h.log.entries.map { it.outcome.name to it.detail })
    }

    @Test
    fun theServersRefusalIsAFailureAndLogged() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val forbidden = KubeFailure.Forbidden(AccessQuery("create", GroupKind.CORE_GROUP, "pods", "exec", "api-1"), "shop")
        h.port(lab.id).refusal = { ExecFailure.Kube(forbidden) }
        assertEquals(ExecProgress.Failed(ExecFailure.Kube(forbidden)), h.shell(lab.id, Confirmation.Implicit()))
        h.port(lab.id).refusal = { ExecFailure.ContainerNotRunning }
        assertEquals(ExecProgress.Failed(ExecFailure.ContainerNotRunning), h.shell(lab.id, Confirmation.Implicit()))
        assertEquals(
            listOf("STARTED" to null, "FAILED" to "FORBIDDEN", "STARTED" to null, "FAILED" to "CONTAINER_NOT_RUNNING"),
            h.log.entries.map { it.outcome.name to it.detail },
        )
    }

    /**
     * The connection broke before the shell opened: kube-kmp says so whenever the upgrade may have left, so the
     * container may have started the shell. Logged unknown, not failed; the screen still says the connection was lost.
     */
    @Test
    fun anUpgradeThatMayHaveLeftBeforeTheShellOpenedIsUnknown() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.port(lab.id).refusal = { ExecFailure.ConnectionLost }
        assertEquals(ExecProgress.Failed(ExecFailure.ConnectionLost), h.shell(lab.id, Confirmation.Implicit()))
        assertEquals(
            listOf("STARTED" to null, "UNKNOWN" to UnknownReason.CONNECTION_LOST.name),
            h.log.entries.map { it.outcome.name to it.detail },
        )
    }

    /** The word is fixed for a port that would fail an opening with it; pock8s's gives it only once the shell is open. */
    @Test
    fun outputThatIsTooFastHasItsWordInTheLog() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        h.port(lab.id).refusal = { ExecFailure.OutputTooFast }
        assertEquals(ExecProgress.Failed(ExecFailure.OutputTooFast), h.shell(lab.id, Confirmation.Implicit()))
        assertEquals(listOf("STARTED" to null, "FAILED" to "OUTPUT_TOO_FAST"), h.log.entries.map { it.outcome.name to it.detail })
    }

    /** A container name no API server returns (a line break, upper case, empty) opens nothing and logs nothing. */
    @Test
    fun aContainerNameNoServerWouldGiveOpensNothing() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        for (name in listOf("api\ncommand=rm", "api\r", "", "API", "-api", "a".repeat(64))) {
            val hostile = ExecTarget(target.pod, name)
            assertFalse(hostile.hasValidContainer, name)
            val result = withTimeout(5.seconds) { h.open(lab.id, hostile, size, Confirmation.Implicit(), h.shellScope).last() }
            assertEquals(ExecProgress.Failed(ExecFailure.UnknownContainer), result, name)
        }
        assertTrue(ExecTarget(target.pod, "a".repeat(63)).hasValidContainer)
        assertTrue(ExecTarget(target.pod, "istio-proxy-2").hasValidContainer)
        assertTrue(h.port(lab.id).opened.isEmpty())
        assertTrue(h.log.entries.isEmpty())
    }

    @Test
    fun anUnknownClusterOpensNothing() = runTest(timeout = 20.seconds) {
        val h = Harness(this)
        val gone = ClusterId("gone")
        assertEquals(ExecProgress.Failed(ExecFailure.Kube(KubeFailure.UnknownCluster(gone))), h.shell(gone, Confirmation.Implicit()))
    }
}
