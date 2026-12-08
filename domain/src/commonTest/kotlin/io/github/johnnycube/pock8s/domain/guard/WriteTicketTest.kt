package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class WriteTicketTest {
    private val time = TestTimeSource()
    private val window = WriteWindow(time)
    private val guard = ActionGuard(window, fakeSha256, time)
    private val scale = ActionRequest(ActionVerb.SCALE, GroupKind("apps", "Deployment"), "shop", listOf("api"), replicas = 3)
    private val exec = ActionRequest(ActionVerb.EXEC, GroupKind.POD, "shop", listOf("api-1"))

    private suspend fun ticket(request: ActionRequest = scale): WriteTicket {
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(request, labCluster, Confirmation.Implicit)).permit
        return assertIs<Redemption.Granted>(guard.redeem(permit, request, labCluster)).ticket
    }

    @Test
    fun aTicketHandsOutItsRequestOnce() = runTest {
        val ticket = ticket()
        assertEquals(scale, ticket.claim())
        assertNull(ticket.claim())
        assertTrue(!ticket.dryRun)
    }

    @Test
    fun aTicketSomeoneHeldOnToRunsOut() = runTest {
        val ticket = ticket()
        time += ActionGuard.TICKET_LIFETIME
        assertNull(ticket.claim())
    }

    @Test
    fun aDryRunNeedsAWritableCluster() {
        assertNull(guard.dryRunTicket(scale, prodCluster), "production outside the window")
        window.openNow(prodCluster.id)
        val ticket = assertNotNull(guard.dryRunTicket(scale, prodCluster))
        assertTrue(ticket.dryRun)
        assertEquals(scale, ticket.claim())
    }

    @Test
    fun aTicketIsDeadOnceTheAppLockedOrWentToTheBackground() = runTest {
        val ticket = ticket()
        window.closeAll()
        assertNull(ticket.claim())
    }

    @Test
    fun aTicketIsDeadOnceItsWindowClosedEvenIfANewOneOpened() = runTest {
        window.openNow(prodCluster.id)
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, prodCluster, Confirmation.Sheet(held = true))).permit
        val ticket = assertIs<Redemption.Granted>(guard.redeem(permit, scale, prodCluster)).ticket
        window.close(prodCluster.id)
        window.openNow(prodCluster.id)
        assertNull(ticket.claim())
    }

    @Test
    fun aDryRunTicketIsDeadAfterALockToo() {
        val ticket = assertNotNull(guard.dryRunTicket(scale, labCluster))
        window.closeAll()
        assertNull(ticket.claim())
    }

    @Test
    fun execPortForwardAndDrainHaveNoDryRun() {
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

        val relaxed = prodCluster.copy(execCountsAsWrite = false)
        assertEquals(GuardDecision.Proceed(RiskTier.T0_READ, Friction.None), guard.decide(exec, relaxed))
        assertEquals(GuardDecision.Proceed(RiskTier.T0_READ, Friction.None), guard.decide(exec.copy(verb = ActionVerb.PORT_FORWARD), relaxed))
        // Still a ticket, without window and friction: the exec port takes nothing else.
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(exec, relaxed, Confirmation.Implicit)).permit
        val ticket = assertIs<Redemption.Granted>(guard.redeem(permit, exec, relaxed)).ticket
        assertEquals(exec, ticket.claim())
        // The override changes exec only; a scale on the same cluster still needs the window.
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(scale, relaxed))
    }

    @Test
    fun theGuardWaitsOutTheDeleteDelay() = runTest {
        val delete =
            ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf("api-1"), ownedByController = true, hasFinalizers = false)
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(delete, labCluster, Confirmation.Sheet(held = false))).permit
        assertEquals(5.seconds, guard.untilSendable(permit))
        time += 3.seconds
        assertEquals(2.seconds, guard.untilSendable(permit))
        time += 3.seconds
        assertEquals(0.seconds, guard.untilSendable(permit))
    }
}
