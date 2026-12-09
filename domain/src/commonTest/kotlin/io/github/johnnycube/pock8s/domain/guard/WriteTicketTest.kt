package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class WriteTicketTest {
    private val time = TestTimeSource()
    private val authority = TestWriteAuthority(time, sha256 = fakeSha256)
    private val window = authority.window
    private val guard = authority.guard
    private val scale = ActionRequest(ActionVerb.SCALE, GroupKind("apps", "Deployment"), "shop", listOf("api"), replicas = 3)
    private val exec = execRequest()

    private suspend fun ticket(request: ActionRequest = scale): WriteTicket {
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(request, labCluster, Confirmation.Implicit)).permit
        return assertIs<Redemption.Granted>(guard.redeem(permit, request, labCluster)).ticket
    }

    @Test
    fun aTicketHandsOutItsRequestOnce() = runTest {
        val ticket = ticket()
        assertEquals(scale, ticket.claim(guard))
        assertNull(ticket.claim(guard))
        assertTrue(!ticket.dryRun)
    }

    /**
     * The app has one write authority, and a port claims a ticket with it. A ticket of a second one (a second window and
     * guard, as the review of 9 December 2026 built in a feature) hands out nothing there, also when that authority holds
     * an open window, and it is spent: [WriteTicket.stillAllowed] is false, and the right authority gets nothing either.
     */
    @Test
    fun aTicketOfASecondAuthorityIsRefused() = runTest {
        val second = TestWriteAuthority(time, sha256 = fakeSha256)
        val theirs = run {
            val permit = assertIs<ConfirmOutcome.Permitted>(second.guard.confirm(scale, labCluster, Confirmation.Implicit)).permit
            assertIs<Redemption.Granted>(second.guard.redeem(permit, scale, labCluster)).ticket
        }
        assertNull(theirs.claim(guard))
        assertFalse(theirs.stillAllowed())
        assertNull(theirs.claim(second.guard))
        // A dry run of a second authority with its own window open on production: the same.
        second.window.openNow(prodCluster.id)
        val dryRun = assertNotNull(second.guard.dryRunTicket(scale, prodCluster))
        assertNull(dryRun.claim(guard))
        // And ours still works with ours.
        assertEquals(scale, ticket().claim(guard))
    }

    /**
     * The forged ticket of the review of 9 December 2026: no permit, no confirmation, no window, minted on a fresh
     * authority (the forgery's `WriteWindow()`). It no longer compiles outside `domain` (`CapabilityFenceTest`); built by
     * the test fixture, the app's authority still refuses it, on production as on a lab cluster.
     */
    @Test
    fun aForgedShapedTicketIsRefused() {
        val forger = TestWriteAuthority(time, sha256 = fakeSha256)
        val forged = forger.ticket(prodCluster.id, readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET))
        // Even while our own window on that cluster is open.
        window.openNow(prodCluster.id)
        assertNull(forged.claim(guard))
        assertFalse(forged.stillAllowed())
        assertNull(forger.ticket(labCluster.id, scale).claim(guard))
        // The fixture's own ports would send it: the refusal is the authority, not the shape.
        assertEquals(scale, forger.ticket(labCluster.id, scale).claim(forger.guard))
    }

    @Test
    fun aTicketSomeoneHeldOnToRunsOut() = runTest {
        val ticket = ticket()
        time += ActionGuard.TICKET_LIFETIME
        assertNull(ticket.claim(guard))
    }

    @Test
    fun aDryRunNeedsAWritableCluster() = runTest {
        assertNull(guard.dryRunTicket(scale, prodCluster), "production outside the window")
        window.openNow(prodCluster.id)
        val ticket = assertNotNull(guard.dryRunTicket(scale, prodCluster))
        assertTrue(ticket.dryRun)
        assertEquals(scale, ticket.claim(guard))
    }

    @Test
    fun aTicketIsDeadOnceTheAppLockedOrWentToTheBackground() = runTest {
        val ticket = ticket()
        window.closeAll()
        assertNull(ticket.claim(guard))
    }

    @Test
    fun aTicketIsDeadOnceItsWindowClosedEvenIfANewOneOpened() = runTest {
        window.openNow(prodCluster.id)
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, prodCluster, Confirmation.Sheet(held = true))).permit
        val ticket = assertIs<Redemption.Granted>(guard.redeem(permit, scale, prodCluster)).ticket
        window.close(prodCluster.id)
        window.openNow(prodCluster.id)
        assertNull(ticket.claim(guard))
    }

    @Test
    fun aDryRunTicketIsDeadAfterALockToo() = runTest {
        val ticket = assertNotNull(guard.dryRunTicket(scale, labCluster))
        window.closeAll()
        assertNull(ticket.claim(guard))
    }

    @Test
    fun execPortForwardAndDrainHaveNoDryRun() = runTest {
        val drain = ActionRequest(ActionVerb.DRAIN, GroupKind.NODE, null, listOf("node-1"))
        for (request in listOf(exec, exec.copy(verb = ActionVerb.PORT_FORWARD), drain)) {
            assertNull(guard.dryRunTicket(request, labCluster), request.verb.name)
            assertNull(guard.dryRunTicket(request, labCluster.copy(execCountsAsWrite = false)), request.verb.name)
        }
    }

    @Test
    fun readsHaveNoTicket() = runTest {
        val logs = ActionRequest(ActionVerb.LOGS, GroupKind.POD, "shop", listOf("api-1"))
        assertNull(guard.dryRunTicket(logs, labCluster))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(logs, labCluster, Confirmation.Implicit))
    }

    @Test
    fun execCountsAsAWriteUnlessTheClusterSaysOtherwise() = runTest {
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(exec, prodCluster))
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(exec.copy(verb = ActionVerb.PORT_FORWARD), prodCluster))

        // A Lab cluster behind a window, as every import starts: the setting applies there.
        val relaxed = prodCluster.copy(environment = Environment.LAB, execCountsAsWrite = false)
        assertEquals(GuardDecision.Proceed(RiskTier.T0_READ, Friction.None), guard.decide(exec, relaxed))
        assertEquals(GuardDecision.Proceed(RiskTier.T0_READ, Friction.None), guard.decide(exec.copy(verb = ActionVerb.PORT_FORWARD), relaxed))
        // Still a ticket, without window and friction: the exec port takes nothing else.
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(exec, relaxed, Confirmation.Implicit)).permit
        val ticket = assertIs<Redemption.Granted>(guard.redeem(permit, exec, relaxed)).ticket
        assertEquals(exec, ticket.claim(guard))
        // The override changes exec only; a scale on the same cluster still needs the window.
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(scale, relaxed))
    }

    /**
     * On production the setting relaxes nothing. Exec and port-forward still
     * need the window, and a shell inside it the typed container; the stored choice stays for a later Lab environment.
     */
    @Test
    fun onProductionExecCountsAsAWriteWhateverTheSettingSays() = runTest {
        val relaxed = prodCluster.copy(execCountsAsWrite = false)
        assertEquals(true, relaxed.execIsAWrite)
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(exec, relaxed))
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(exec.copy(verb = ActionVerb.PORT_FORWARD), relaxed))
        assertIs<ConfirmOutcome.RequiresWriteWindow>(guard.confirm(exec, relaxed, Confirmation.Implicit))

        window.openNow(relaxed.id)
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, "api", true)
        assertEquals(GuardDecision.Proceed(RiskTier.T3_DESTRUCTIVE_WIDE, typed), guard.decide(exec, relaxed))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(exec, relaxed, Confirmation.Implicit))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(exec, relaxed, Confirmation.Typed("api-1")))
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(exec, relaxed, Confirmation.Typed("api"))).permit
        val ticket = assertIs<Redemption.Granted>(guard.redeem(permit, exec, relaxed)).ticket
        // The ticket is bound to the window like any production write.
        window.close(relaxed.id)
        assertNull(ticket.claim(guard))
    }

    /** On a Lab cluster without a window the setting makes exec a read, as before the decision. */
    @Test
    fun onALabClusterTheSettingStillMakesExecARead() = runTest {
        val relaxed = labCluster.copy(execCountsAsWrite = false)
        assertEquals(false, relaxed.execIsAWrite)
        assertEquals(GuardDecision.Proceed(RiskTier.T0_READ, Friction.None), guard.decide(exec, relaxed))
        assertEquals(GuardDecision.Proceed(RiskTier.T1_REVERSIBLE, Friction.UndoSnackbar), guard.decide(exec, labCluster))
    }

    @Test
    fun theGuardWaitsOutTheDeleteDelay() = runTest {
        val delete =
            readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET)
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(delete, labCluster, Confirmation.Sheet(held = false))).permit
        assertEquals(5.seconds, guard.untilSendable(permit))
        time += 3.seconds
        assertEquals(2.seconds, guard.untilSendable(permit))
        time += 3.seconds
        assertEquals(0.seconds, guard.untilSendable(permit))
    }
}
