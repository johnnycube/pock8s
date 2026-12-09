package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.testing.Fixtures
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
        assertEquals(scale, ticket.sentBy(guard))
        assertNull(ticket.sentBy(guard))
        assertTrue(!ticket.dryRun)
    }

    /**
     * The app has one write authority, and a port sends a ticket only when it issued it. A ticket of a second one (a
     * second window and guard, as the review of 9 December 2026 built in a feature) hands out nothing there, also when
     * that authority holds an open window: [WriteTicket.stillAllowed] stays false.
     */
    @Test
    fun aTicketOfASecondAuthorityIsRefused() = runTest {
        val second = TestWriteAuthority(time, sha256 = fakeSha256)
        val theirs = run {
            val permit = assertIs<ConfirmOutcome.Permitted>(second.guard.confirm(scale, labCluster, Confirmation.Implicit)).permit
            assertIs<Redemption.Granted>(second.guard.redeem(permit, scale, labCluster)).ticket
        }
        assertNull(theirs.sentBy(guard))
        assertFalse(theirs.stillAllowed())
        // Not spent by the refusal: what a second authority does with its own ticket is no business of ours.
        assertEquals(scale, theirs.sentBy(second.guard))
        // A dry run of a second authority with its own window open on production: the same.
        second.window.openNow(prodCluster.id)
        val dryRun = assertNotNull(second.guard.dryRunTicket(scale, prodCluster))
        assertNull(dryRun.sentBy(guard))
        // And ours still works with ours.
        assertEquals(scale, ticket().sentBy(guard))
    }

    /**
     * The forged ticket of the review of 9 December 2026: no permit, no confirmation, no window, minted on a fresh
     * authority (the forgery's `WriteWindow()`). It no longer compiles outside `domain` (`CapabilityFenceTest`); built by
     * the test fixture, the app's authority still refuses it, on production as on a lab cluster.
     */
    @Test
    fun aForgedShapedTicketIsRefused() = runTest {
        val forger = TestWriteAuthority(time, sha256 = fakeSha256)
        val forged = forger.ticket(prodCluster.id, readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET))
        // Even while our own window on that cluster is open.
        window.openNow(prodCluster.id)
        assertNull(forged.sentBy(guard))
        assertFalse(forged.stillAllowed())
        assertNull(forger.ticket(labCluster.id, scale).sentBy(guard))
        // The fixture's own ports would send it: the refusal is the authority, not the shape.
        assertEquals(scale, forger.ticket(labCluster.id, scale).sentBy(forger.guard))
    }

    @Test
    fun aTicketSomeoneHeldOnToRunsOut() = runTest {
        val ticket = ticket()
        time += ActionGuard.TICKET_LIFETIME
        assertNull(ticket.sentBy(guard))
    }

    @Test
    fun aDryRunNeedsAWritableCluster() = runTest {
        assertNull(guard.dryRunTicket(scale, prodCluster), "production outside the window")
        window.openNow(prodCluster.id)
        val ticket = assertNotNull(guard.dryRunTicket(scale, prodCluster))
        assertTrue(ticket.dryRun)
        assertEquals(scale, ticket.sentBy(guard))
    }

    @Test
    fun aTicketIsDeadOnceTheAppLockedOrWentToTheBackground() = runTest {
        val ticket = ticket()
        window.closeAll()
        assertNull(ticket.sentBy(guard))
    }

    @Test
    fun aTicketIsDeadOnceItsWindowClosedEvenIfANewOneOpened() = runTest {
        window.openNow(prodCluster.id)
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, prodCluster, Confirmation.Sheet(held = true))).permit
        val ticket = assertIs<Redemption.Granted>(guard.redeem(permit, scale, prodCluster)).ticket
        window.close(prodCluster.id)
        window.openNow(prodCluster.id)
        assertNull(ticket.sentBy(guard))
    }

    @Test
    fun aDryRunTicketIsDeadAfterALockToo() = runTest {
        val ticket = assertNotNull(guard.dryRunTicket(scale, labCluster))
        window.closeAll()
        assertNull(ticket.sentBy(guard))
    }

    @Test
    fun execPortForwardAndDrainHaveNoDryRun() = runTest {
        val drain = ActionRequest(ActionVerb.DRAIN, GroupKind.NODE, null, listOf("node-1"))
        for (request in listOf(exec, exec.revised(verb = ActionVerb.PORT_FORWARD), drain)) {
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
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(exec.revised(verb = ActionVerb.PORT_FORWARD), prodCluster))

        // A Lab cluster behind a window, as every import starts: the setting applies there.
        val relaxed = prodCluster.copy(environment = Environment.LAB, execCountsAsWrite = false)
        assertEquals(GuardDecision.Proceed(RiskTier.T0_READ, Friction.None), guard.decide(exec, relaxed))
        assertEquals(GuardDecision.Proceed(RiskTier.T0_READ, Friction.None), guard.decide(exec.revised(verb = ActionVerb.PORT_FORWARD), relaxed))
        // Still a ticket, without window and friction: the exec port takes nothing else.
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(exec, relaxed, Confirmation.Implicit)).permit
        val ticket = assertIs<Redemption.Granted>(guard.redeem(permit, exec, relaxed)).ticket
        assertEquals(exec, ticket.sentBy(guard))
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
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(exec.revised(verb = ActionVerb.PORT_FORWARD), relaxed))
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
        assertNull(ticket.sentBy(guard))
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

    /** The write channel's way in (M4-5 step A2): the issuer first, then the request, once, while the ticket holds. */
    @Test
    fun takeSendHandsOutTheRequestOnceWhileTheTicketHolds() = runTest {
        val ticket = ticket()
        assertTrue(ticket.issuedBy(guard))
        assertFalse(ticket.stillAllowed(), "nothing handed out yet")
        assertEquals(scale, ticket.takeSend())
        assertTrue(ticket.stillAllowed())
        assertNull(ticket.takeSend())
        assertNull(ticket.sentBy(guard))
        val late = ticket()
        time += ActionGuard.TICKET_LIFETIME
        assertNull(late.takeSend())
        val locked = ticket()
        window.closeAll()
        assertNull(locked.takeSend())
    }

    /** A ticket of a second authority is no ticket of ours, and asking [WriteTicket.issuedBy] spends nothing. */
    @Test
    fun aSecondAuthoritysTicketIsNotIssuedByOurs() = runTest {
        val forger = TestWriteAuthority(time, sha256 = fakeSha256)
        val forged = forger.ticket(labCluster.id, scale)
        assertFalse(forged.issuedBy(guard))
        assertTrue(forged.issuedBy(forger.guard))
        assertTrue(ticket().issuedBy(guard))
    }

    /**
     * The ticket carries the server of the confirmed cluster as the guard read it from its own repository, not anything a
     * caller handed in: the channel refuses a client of any other server.
     */
    @Test
    fun aTicketCarriesTheServerTheGuardRead() = runTest {
        val ticket = ticket()
        assertTrue(ticket.server.admits("https://lab.example.com:6443", Fixtures.endpoint().tls))
        assertFalse(ticket.server.admits("https://prod.example.com:6443", Fixtures.endpoint().tls))
        val dryRun = assertNotNull(guard.dryRunTicket(scale, labCluster))
        assertTrue(dryRun.server.admits("https://LAB.example.com:6443/", Fixtures.endpoint().tls))
        // A forged ticket of a cluster its guard does not know goes nowhere.
        val forged = TestWriteAuthority(time).ticket(labCluster.id, scale)
        assertFalse(forged.server.admits("https://lab.example.com:6443", Fixtures.endpoint().tls))
    }

    /** Editing the server or its TLS server name between confirming and sending needs a new confirmation. */
    @Test
    fun aServerEditedAfterTheConfirmationSendsNothing() = runTest {
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, labCluster, Confirmation.Implicit)).permit
        val stored = checkNotNull(authority.clusters.find(labCluster.id))
        authority.clusters.save(stored.copy(endpoint = Fixtures.endpoint("https://other.example.com:6443")))
        assertEquals(Redemption.Refused(Redemption.Reason.RISK_CHANGED), guard.redeem(permit, scale, labCluster.id))

        val second = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, labCluster, Confirmation.Implicit)).permit
        val again = checkNotNull(authority.clusters.find(labCluster.id))
        authority.clusters.save(again.copy(endpoint = again.endpoint.copy(tls = TlsMode.Verified(TrustRoots.System, serverName = "api.internal"))))
        assertEquals(Redemption.Refused(Redemption.Reason.RISK_CHANGED), guard.redeem(second, scale, labCluster.id))

        // Another CA for the same URL is another server too (A2 review L8).
        val third = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, labCluster, Confirmation.Implicit)).permit
        val withCa = checkNotNull(authority.clusters.find(labCluster.id))
        authority.clusters.save(withCa.copy(endpoint = withCa.endpoint.copy(tls = TlsMode.Verified(TrustRoots.CustomCa("CA")))))
        assertEquals(Redemption.Refused(Redemption.Reason.RISK_CHANGED), guard.redeem(third, scale, labCluster.id))
    }

    /**
     * A running port-forward's connections: the window and the trip to the background do not end them, the lock
     * does, and so do its deadline in the background and the forward's maximum duration, each checked by the ticket
     * itself on the clock that counts deep sleep, without waiting for a timer.
     */
    @Test
    fun aForwardsTicketHoldsUntilTheLockItsDeadlineOrItsMaximumDuration() = runTest {
        suspend fun confirmed(): WriteTicket = ticket().also { it.takeSend() }
        assertFalse(ticket().sessionHolds(), "nothing handed out")

        val background = confirmed()
        assertTrue(background.sessionHolds())
        time += ActionGuard.TICKET_LIFETIME
        window.closeAll()
        assertTrue(background.sessionHolds(), "past the ticket's lifetime and a trip to the background, which closes every window")
        window.lockDueAt(time.markNow() + 5.seconds)
        assertTrue(background.sessionHolds())
        time += 5.seconds
        assertFalse(background.sessionHolds(), "the lock's deadline passed, though the lock's timer did not fire")
        window.lockDueAt(null)
        assertTrue(background.sessionHolds(), "back in the foreground before the lock")

        val locked = confirmed()
        window.locked()
        assertFalse(locked.sessionHolds())

        val long = confirmed()
        time += PortForwardLimits.maxDuration - 1.seconds
        assertTrue(long.sessionHolds())
        time += 1.seconds
        assertFalse(long.sessionHolds())
    }

    /** What a port of [guard] does: the request only when [guard] issued the ticket, then [WriteTicket.takeSend]. */
    private fun WriteTicket.sentBy(guard: ActionGuard): ActionRequest? = if (issuedBy(guard)) takeSend() else null
}
