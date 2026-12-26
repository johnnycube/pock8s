package io.github.johnnycube.pock8s.domain.usecase.write

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.guard.readDelete
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.port.WritePort
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.RemoveCluster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The acceptance test of the production guard rails: no write reaches a production cluster outside the write window.
 * "Reaches" is measured at the port the gateway implements
 * ([io.github.johnnycube.pock8s.domain.testing.FakeWritePort.sent]), and `WriteGateArchitectureTest` shows that every
 * write must come through [WriteGate] to get there.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WriteGateTest {
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    private val scale = ActionRequest(
        ActionVerb.SCALE,
        GroupKind.DEPLOYMENT,
        "shop",
        listOf("api"),
        subresource = "scale",
        patchType = PatchType.MERGE,
        body = """{"spec":{"replicas":3}}""",
        replicas = 3,
    )
    private val deletePod = readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET)
    private val deleteDeployment = ActionRequest(ActionVerb.DELETE, GroupKind.DEPLOYMENT, "shop", listOf("api"))

    /** Every write verb, each with the confirmation its friction asks for inside a production window. */
    private val everyWrite: List<Pair<ActionRequest, Confirmation>> = ActionVerb.entries.filterNot {
        // No reviewed row names a reconcile: the guard refuses it before anything else (StandardActionsTest).
        it.isRead || it == ActionVerb.RECONCILE
    }.map { verb ->
        val request = StandardFixtures.reviewed(verb) ?: when (verb) {
            ActionVerb.DELETE -> deleteDeployment
            ActionVerb.APPLY, ActionVerb.CREATE, ActionVerb.UPDATE -> ActionRequest(
                verb,
                GroupKind.CONFIG_MAP,
                "shop",
                listOf("cfg"),
                body = "{}",
            )
            ActionVerb.PATCH -> ActionRequest(verb, GroupKind.DEPLOYMENT, "shop", listOf("api"), patchType = PatchType.MERGE, body = "{}")
            ActionVerb.EXEC -> ExecRequests.request(ExecTarget(ObjectRef(GroupKind.POD, "shop", "api-1"), "api"))
            ActionVerb.PORT_FORWARD -> ActionRequest(verb, GroupKind.POD, "shop", listOf("api-1"))
            ActionVerb.CORDON, ActionVerb.UNCORDON, ActionVerb.DRAIN -> ActionRequest(verb, GroupKind.NODE, null, listOf("node-1"))
            else -> ActionRequest(verb, GroupKind.DEPLOYMENT, "shop", listOf("api"), replicas = 2)
        }
        request to strongest(request)
    }

    private fun strongest(request: ActionRequest): Confirmation = when (request.verb) {
        ActionVerb.APPLY, ActionVerb.CREATE, ActionVerb.UPDATE -> Confirmation.DiffAccepted(held = true)
        ActionVerb.DELETE, ActionVerb.DRAIN, ActionVerb.PORT_FORWARD -> Confirmation.Typed(request.names.single())
        ActionVerb.EXEC -> Confirmation.Typed(checkNotNull(ExecRequests.spec(request)).container)
        else -> Confirmation.Sheet(held = true)
    }

    private inner class Harness(scope: TestScope) {
        val time = scope.testScheduler.timeSource
        val clock = TestTime()
        val verifier = FakeReauthProofVerifier()
        val clusters = FakeClusterRepository(listOf(prod, lab))
        val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters = clusters)
        val window = authority.window
        val guard = authority.guard
        val sessions = FakeClusterSessions(time)
        val log = FakeActionLogStore()
        val gate = authority.writeGate(clusters, sessions, log, clock, SequentialIds())
        val preview = authority.previewWrite(clusters, sessions, log, clock, SequentialIds())

        fun gateOn(log: ActionLogStore) = authority.writeGate(clusters, sessions, log, clock, SequentialIds())

        /**
         * [confirmation], with the receipt of an accepted dry run of [request] for an edit, an apply or a create, which the
         * guard confirms on nothing else.
         */
        suspend fun withReceipt(cluster: ClusterId, request: ActionRequest, confirmation: Confirmation): Confirmation =
            if (request.verb == ActionVerb.UPDATE || request.verb == ActionVerb.APPLY || request.verb == ActionVerb.CREATE) {
                Confirmation.DiffAccepted(checkNotNull(preview.dryRun(cluster, request).receipt), held = true)
            } else {
                confirmation
            }

        fun sent(cluster: ClusterId = prod.id) = sessions.session(cluster).writes.sent

        fun removal(navigation: NavigationStateStore = FakeNavigationStateStore()): RemoveCluster {
            val store = ClusterStore(clusters, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeCredentialVault())
            return RemoveCluster(
                clusters, store, sessions, navigation, FakeOidcLogin(), clock, FakeSecurityLog(), idlePortForwards(), window,
            )
        }

        suspend fun openWindow(cluster: ClusterId = prod.id) {
            val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(cluster))
            assertIs<OpenWriteWindow.Result.Opened>(authority.openWriteWindow(cluster, proof))
        }
    }

    @Test
    fun noWriteReachesAProductionClusterOutsideTheWriteWindow() = runTest {
        val h = Harness(this)
        for ((request, confirmation) in everyWrite) {
            assertEquals(WriteProgress.RequiresWriteWindow, h.gate(prod.id, request, confirmation).last(), request.verb.name)
        }
        assertTrue(h.sent().isEmpty())
        assertTrue(h.log.entries.isEmpty(), "nothing was confirmed, so nothing is an action")

        // The same writes inside the window reach the cluster.
        h.openWindow()
        for ((request, confirmation) in everyWrite) {
            assertIs<WriteProgress.Finished>(
                h.gate(prod.id, request, h.withReceipt(prod.id, request, confirmation)).last(),
                request.verb.name,
            )
        }
        val sendable = everyWrite.map { it.first }
        assertEquals(sendable, h.sent())
    }

    @Test
    fun aWindowThatRanOutIsClosed() = runTest {
        val h = Harness(this)
        h.openWindow()
        advanceTimeBy(10.minutes)
        assertEquals(WriteProgress.RequiresWriteWindow, h.gate(prod.id, scale, Confirmation.Sheet(held = true)).last())
        assertTrue(h.sent().isEmpty())
    }

    @Test
    fun aWindowOfAnotherClusterDoesNotCount() = runTest {
        val h = Harness(this)
        val prodUs = Fixtures.cluster("prod-us", "prod-us", "PUS", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
        h.clusters.save(prodUs)
        h.openWindow(prodUs.id)
        assertEquals(WriteProgress.RequiresWriteWindow, h.gate(prod.id, scale, Confirmation.Sheet(held = true)).last())
        assertTrue(h.sent().isEmpty())
    }

    @Test
    fun aWindowThatClosesDuringTheDeleteDelayStopsTheDelete() = runTest {
        val h = Harness(this)
        h.openWindow()
        val progress = mutableListOf<WriteProgress>()
        val job = launch { h.gate(prod.id, deletePod, Confirmation.Sheet(held = true)).toList(progress) }
        advanceTimeBy(3.seconds)
        h.window.close(prod.id)
        job.join()
        assertEquals(WriteProgress.Refused(Redemption.Reason.WINDOW_CLOSED), progress.last())
        assertTrue(h.sent().isEmpty())
        assertEquals(ActionOutcome.REFUSED, h.log.entries.single().outcome)
        assertEquals("WINDOW_CLOSED", h.log.entries.single().detail)
    }

    @Test
    fun aLockOrTheBackgroundDuringTheDelayStopsTheDeleteOnEveryCluster() = runTest {
        val h = Harness(this)
        val progress = mutableListOf<WriteProgress>()
        val job = launch { h.gate(lab.id, deletePod, Confirmation.Sheet(held = false)).toList(progress) }
        advanceTimeBy(1.seconds)
        // AppLock calls this on lock and when the app goes to the background.
        h.window.closeAll()
        job.join()
        assertEquals(WriteProgress.Refused(Redemption.Reason.CANCELLED), progress.last())
        assertTrue(h.sent(lab.id).isEmpty())
    }

    /**
     * A second gate on the app's own guard, with a repository of its own that lists the production cluster as an open
     * lab cluster, gets nothing more. The guard reads the profile from its own repository, so it asks for the window,
     * and inside the window for the production friction; a cluster only the gate's repository knows gets no permit at
     * all.
     */
    @Test
    fun aGateWithARepositoryOfItsOwnCannotLowerTheProfile() = runTest {
        val h = Harness(this)
        val lowered = prod.copy(profile = prod.profile.copy(environment = Environment.LAB, writePolicy = WritePolicy.OPEN))
        val invented = Fixtures.cluster("ghost", "ghost", "GHO", Environment.LAB, WritePolicy.OPEN)
        val rogue = h.authority.writeGate(FakeClusterRepository(listOf(lowered, invented)), h.sessions, h.log, h.clock, SequentialIds())

        assertEquals(WriteProgress.RequiresWriteWindow, rogue(prod.id, scale, Confirmation.Implicit()).last())
        h.openWindow()
        assertIs<WriteProgress.Rejected>(rogue(prod.id, scale, Confirmation.Implicit()).last())
        assertIs<WriteProgress.Rejected>(rogue(invented.id, scale.revised(), Confirmation.Implicit()).last())
        assertTrue(h.sent().isEmpty())
        assertTrue(h.sent(invented.id).isEmpty())
        // The same gate with the confirmation the stored profile asks for goes through: the guard decided, not the gate.
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), rogue(prod.id, scale, Confirmation.Sheet(held = true)).last())
    }

    @Test
    fun aWindowDoesNotSurviveTheProcess() = runTest {
        val h = Harness(this)
        h.openWindow()
        // A new process builds a new graph: the window lives in memory only and starts closed.
        val restarted = TestWriteAuthority(
            h.time,
            sha256 = FakeSha256,
            clusters = h.clusters,
        ).writeGate(h.clusters, h.sessions, h.log, h.clock, SequentialIds())
        assertEquals(WriteProgress.RequiresWriteWindow, restarted(prod.id, scale, Confirmation.Sheet(held = true)).last())
        assertTrue(h.sent().isEmpty())
    }

    @Test
    fun aClusterThatBecameProductionAfterTheConfirmationGetsNothing() = runTest {
        val h = Harness(this)
        val progress = mutableListOf<WriteProgress>()
        val job = launch { h.gate(lab.id, deletePod, Confirmation.Sheet(held = false)).toList(progress) }
        advanceTimeBy(2.seconds)
        h.clusters.save(lab.copy(profile = lab.profile.copy(environment = Environment.PRODUCTION, writePolicy = WritePolicy.WRITE_WINDOW)))
        job.join()
        assertEquals(WriteProgress.Refused(Redemption.Reason.WINDOW_CLOSED), progress.last())
        assertTrue(h.sent(lab.id).isEmpty())
    }

    @Test
    fun everyDeleteWaitsFiveSecondsAndCanBeCancelled() = runTest {
        val h = Harness(this)
        h.gate(lab.id, deletePod, Confirmation.Sheet(held = false)).test {
            assertEquals(WriteProgress.Confirmed(RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds), awaitItem())
            advanceTimeBy(4_999)
            runCurrent()
            assertTrue(h.sent(lab.id).isEmpty(), "not before five seconds")
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        assertTrue(h.sent(lab.id).isEmpty())
        val entry = h.log.entries.single()
        assertEquals(ActionOutcome.CANCELLED, entry.outcome)

        val start = testScheduler.currentTime
        h.gate(lab.id, deletePod, Confirmation.Sheet(held = false)).test {
            assertIs<WriteProgress.Confirmed>(awaitItem())
            assertEquals(WriteProgress.Sending, awaitItem())
            assertEquals(WriteProgress.Finished(WriteResult.Accepted()), awaitItem())
            awaitComplete()
        }
        assertEquals(listOf(deletePod), h.sent(lab.id))
        assertEquals(5_000L, testScheduler.currentTime - start)
    }

    @Test
    fun noDeleteWithoutConfirmation() = runTest {
        val h = Harness(this)
        // A hotkey or a pinned command has no sheet behind it: Implicit is never enough for a delete.
        assertIs<WriteProgress.Rejected>(h.gate(lab.id, deletePod, Confirmation.Implicit()).last())
        assertIs<WriteProgress.Rejected>(h.gate(lab.id, deleteDeployment, Confirmation.Sheet(held = true)).last())
        assertTrue(h.sent(lab.id).isEmpty())
    }

    @Test
    fun aReversibleWriteOutsideProductionRunsAtOnce() = runTest {
        val h = Harness(this)
        val progress = h.gate(lab.id, scale, Confirmation.Implicit()).toList()
        assertEquals(
            listOf(
                WriteProgress.Confirmed(RiskTier.T1_REVERSIBLE, Duration.ZERO),
                WriteProgress.Sending,
                WriteProgress.Finished(WriteResult.Accepted()),
            ),
            progress,
        )
        assertEquals(0L, testScheduler.currentTime)
    }

    /**
     * A write the channel did not send because the session's server is not the confirmed one is its own outcome, and
     * the log names it.
     */
    @Test
    fun aServerThatChangedIsRefusedAndLoggedAsSuch() = runTest {
        val h = Harness(this)
        h.sessions.session(lab.id).writes.result = { WriteResult.ServerChanged }
        assertEquals(WriteProgress.Finished(WriteResult.ServerChanged), h.gate(lab.id, scale, Confirmation.Implicit()).last())
        assertEquals(
            listOf(ActionOutcome.STARTED to null, ActionOutcome.REFUSED to "SERVER_CHANGED"),
            h.log.entries.map { it.outcome to it.detail },
        )
    }

    /** A lapse before a later attempt is logged apart from a plain lapse: REFUSED with its own word. */
    @Test
    fun aLapseAfterAnAttemptIsLoggedApartFromAPlainLapse() = runTest {
        val h = Harness(this)
        h.sessions.session(lab.id).writes.result = { WriteResult.Lapsed }
        assertEquals(WriteProgress.Finished(WriteResult.Lapsed), h.gate(lab.id, scale, Confirmation.Implicit()).last())
        h.sessions.session(lab.id).writes.result = { WriteResult.LapsedAfterAttempt }
        assertEquals(WriteProgress.Finished(WriteResult.LapsedAfterAttempt), h.gate(lab.id, scale, Confirmation.Implicit()).last())
        assertEquals(
            listOf(
                ActionOutcome.STARTED to null,
                ActionOutcome.REFUSED to "LAPSED",
                ActionOutcome.STARTED to null,
                ActionOutcome.REFUSED to "LAPSED_AFTER_ATTEMPT",
            ),
            h.log.entries.map { it.outcome to it.detail },
        )
    }

    @Test
    fun everyConfirmedActionIsLoggedWithItsOutcome() = runTest {
        val h = Harness(this)
        h.sessions.session(lab.id).access.subject = AccessSubject("ada@example.com")
        h.sessions.session(lab.id).writes.result = { WriteResult.Failed(KubeFailure.Server(409, "the object has been modified")) }
        h.gate(lab.id, scale, Confirmation.Implicit()).last()

        val (started, entry) = h.log.entries
        assertEquals(ActionOutcome.STARTED, started.outcome)
        assertEquals(started.attempt, entry.attempt)
        assertEquals(started.copy(outcome = ActionOutcome.FAILED, detail = "SERVER_409"), entry)
        assertEquals(h.clock.now(), entry.at)
        assertEquals(lab.id, entry.cluster)
        assertEquals("LAB", entry.clusterCode)
        assertEquals("homelab", entry.clusterName)
        assertEquals(Environment.LAB, entry.environment)
        assertEquals("ada@example.com", entry.identity)
        assertEquals(ActionVerb.SCALE, entry.verb)
        assertEquals(GroupKind.DEPLOYMENT, entry.target)
        assertEquals("shop", entry.namespace)
        assertEquals(listOf("api"), entry.names)
        assertEquals("scale", entry.subresource)
        assertEquals(RiskTier.T1_REVERSIBLE, entry.tier)
        assertEquals(ActionOutcome.FAILED, entry.outcome)
        // The server's message can quote what was sent; only the status goes to the log.
        assertEquals("SERVER_409", entry.detail)
    }

    /** A webhook's refusal is logged by its code only: its message names the webhook and may quote what was sent. */
    @Test
    fun anAdmissionRefusalIsLoggedWithoutItsText() = runTest {
        val h = Harness(this)
        val message = "admission webhook \"guard.example.com\" denied the request: replicas 7 is more than 5"
        val denied = KubeFailure.AdmissionDenied(
            403,
            message,
            listOf(InvalidCause("spec.replicas", null, "more than 5")),
            byWebhookOrPolicy = true,
        )
        h.sessions.session(lab.id).writes.result = { WriteResult.Failed(denied) }
        assertEquals(WriteProgress.Finished(WriteResult.Failed(denied)), h.gate(lab.id, scale, Confirmation.Implicit()).last())
        val entry = h.log.entries.last()
        assertEquals(ActionOutcome.FAILED to "ADMISSION_DENIED_403", entry.outcome to entry.detail)
        assertFalse("guard.example.com" in entry.toString() || "replicas" in "$denied")
    }

    /** A 403 in other words than RBAC's or a webhook's is the cluster's refusal, logged by its code only. */
    @Test
    fun theClustersOwnRefusalIsLoggedAsSuchWithoutItsText() = runTest {
        val h = Harness(this)
        val refused = KubeFailure.AdmissionDenied(403, "exceeded quota: pods, requested: pods=1", byWebhookOrPolicy = false)
        h.sessions.session(lab.id).writes.result = { WriteResult.Failed(refused) }
        h.gate(lab.id, scale, Confirmation.Implicit()).last()
        val entry = h.log.entries.last()
        assertEquals(ActionOutcome.FAILED to "REFUSED_403", entry.outcome to entry.detail)
        assertFalse("quota" in entry.toString() || "quota" in "$refused")
    }

    @Test
    fun theIdentityFallsBackToTheKindOfCredential() = runTest {
        val h = Harness(this)
        h.gate(lab.id, scale, Confirmation.Implicit()).last()
        assertEquals(listOf("token", "token"), h.log.entries.map { it.identity })
    }

    @Test
    fun aSessionThatCannotOpenSendsNothingAndIsLogged() = runTest {
        val h = Harness(this)
        h.sessions.failures[lab.id] = KubeFailure.VaultLocked
        assertEquals(
            WriteProgress.Finished(WriteResult.Failed(KubeFailure.VaultLocked)),
            h.gate(lab.id, scale, Confirmation.Implicit()).last(),
        )
        assertEquals("VAULT_LOCKED", h.log.entries.single().detail)
    }

    @Test
    fun aRequestOnItsWayIsNotCancelledAndItsOutcomeIsLogged() = runTest {
        val h = Harness(this)
        val port = h.sessions.session(lab.id).writes
        val job = launch { h.gate(lab.id, scale, Confirmation.Implicit()).toList() }
        port.onSend = { job.cancel() }
        job.join()
        assertEquals(listOf(scale), port.sent)
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), h.log.entries.map { it.outcome })
    }

    @Test
    fun anUnknownClusterGetsNothing() = runTest {
        val h = Harness(this)
        val unknown = ClusterId("gone")
        assertEquals(
            WriteProgress.Finished(WriteResult.Failed(KubeFailure.UnknownCluster(unknown))),
            h.gate(unknown, scale, Confirmation.Implicit()).last(),
        )
    }

    @Test
    fun execOnAClusterWhereItIsNoWriteNeedsNoWindowButStillATicket() = runTest {
        val h = Harness(this)
        // A Lab cluster behind a window: on production the setting relaxes nothing (OpenExecSessionTest).
        h.clusters.save(prod.copy(profile = prod.profile.copy(environment = Environment.LAB, execCountsAsWrite = false)))
        val exec = ExecRequests.request(ExecTarget(ObjectRef(GroupKind.POD, "shop", "api-1"), "api"))
        var ticketed = false
        val result = h.gate.send(prod.id, exec, Confirmation.Implicit()) { _, ticket ->
            ticketed = ticket.issuedBy(h.guard) && ticket.takeSend() == exec
            WriteResult.Accepted()
        }.last()
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), result)
        assertTrue(ticketed)
        assertEquals(listOf(RiskTier.T0_READ, RiskTier.T0_READ), h.log.entries.map { it.tier })
    }

    @Test
    fun aWriteDoesNotGoOutAfterALockWhileTheScreenStillShowsSending() = runTest {
        // A screen that waits on Sending, a snackbar for example, must not hold a write past a lock.
        val h = Harness(this)
        h.openWindow()
        val progress = mutableListOf<WriteProgress>()
        val job = launch {
            h.gate(prod.id, deletePod, Confirmation.Sheet(held = true)).collect { step ->
                progress += step
                if (step == WriteProgress.Sending) delay(10.seconds)
            }
        }
        advanceTimeBy(5.5.seconds)
        assertEquals(WriteProgress.Sending, progress.last())
        h.window.closeAll()
        job.join()
        assertTrue(h.sent().isEmpty(), "sent after the lock")
        assertEquals(WriteProgress.Refused(Redemption.Reason.CANCELLED), progress.last())
        assertEquals(listOf(ActionOutcome.REFUSED), h.log.entries.map { it.outcome })
    }

    @Test
    fun aCancelWhileSendingIsShownSendsNothingAndIsLogged() = runTest {
        val h = Harness(this)
        h.openWindow()
        val seen = h.gate(prod.id, deletePod, Confirmation.Sheet(held = true)).take(2).toList()
        assertEquals(WriteProgress.Sending, seen.last())
        assertTrue(h.sent().isEmpty())
        assertEquals(listOf(ActionOutcome.CANCELLED), h.log.entries.map { it.outcome })
    }

    @Test
    fun aLockBetweenTheRedeemAndTheSendStopsTheRequestAtThePort() = runTest {
        // The ticket checks the lock again when the port claims it, which is later than the guard's last check.
        val h = Harness(this)
        h.openWindow()
        val result = h.gate.send(prod.id, scale, Confirmation.Sheet(held = true)) { session, ticket ->
            h.window.closeAll()
            session.writes.send(ticket)
        }.last()
        assertEquals(WriteProgress.Finished(WriteResult.TicketRefused), result)
        assertTrue(h.sent().isEmpty())
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.REFUSED), h.log.entries.map { it.outcome })
    }

    @Test
    fun aWindowClosedBetweenTheRedeemAndTheSendStopsTheRequestAtThePort() = runTest {
        val h = Harness(this)
        h.openWindow()
        val result = h.gate.send(prod.id, scale, Confirmation.Sheet(held = true)) { session, ticket ->
            h.window.close(prod.id)
            h.openWindow()
            session.writes.send(ticket)
        }.last()
        assertEquals(WriteProgress.Finished(WriteResult.TicketRefused), result, "a new window is not the one confirmed in")
        assertTrue(h.sent().isEmpty())
    }

    /** Confirmed, granted and on its way when the cluster is removed: before the port took the ticket nothing leaves. */
    @Test
    fun aClusterRemovedBetweenTheRedeemAndTheSendStopsTheRequestAtThePort() = runTest {
        val h = Harness(this)
        h.openWindow()
        val port = h.sessions.session(prod.id).writes
        val result = h.gate.send(prod.id, scale, Confirmation.Sheet(held = true)) { _, ticket ->
            h.removal()(prod.id)
            port.send(ticket)
        }.last()
        assertEquals(WriteProgress.Finished(WriteResult.TicketRefused), result)
        assertTrue(port.sent.isEmpty())
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.REFUSED), h.log.entries.map { it.outcome })
    }

    /** A removal may take long, with the row still there: the window is what refuses the write then. */
    @Test
    fun aRemovalThatIsStillOnItsWayDuringTheDeleteDelayStopsTheDelete() = runTest {
        val h = Harness(this)
        h.openWindow()
        val port = h.sessions.session(prod.id).writes
        val progress = mutableListOf<WriteProgress>()
        val job = launch { h.gate(prod.id, deletePod, Confirmation.Sheet(held = true)).toList(progress) }
        advanceTimeBy(3.seconds)
        val stillRemoving = CompletableDeferred<Unit>()
        val slow = object : NavigationStateStore by FakeNavigationStateStore() {
            override suspend fun saveSelection(selection: ClusterSelection) = stillRemoving.await()
        }
        launch { h.removal(slow)(prod.id) }
        job.join()
        stillRemoving.complete(Unit)
        assertEquals(WriteProgress.Refused(Redemption.Reason.WINDOW_CLOSED), progress.last())
        assertTrue(port.sent.isEmpty())
    }

    @Test
    fun aClusterRemovedDuringTheDeleteDelayGetsNothing() = runTest {
        for (cluster in listOf(prod, lab)) {
            val h = Harness(this)
            h.openWindow(cluster.id)
            val port = h.sessions.session(cluster.id).writes
            val progress = mutableListOf<WriteProgress>()
            val job = launch { h.gate(cluster.id, deletePod, Confirmation.Sheet(held = true)).toList(progress) }
            advanceTimeBy(3.seconds)
            assertEquals(Outcome.Success(Unit), h.removal()(cluster.id))
            job.join()
            assertEquals(WriteProgress.Finished(WriteResult.Failed(KubeFailure.UnknownCluster(cluster.id))), progress.last())
            assertTrue(port.sent.isEmpty())
        }
    }

    @Test
    fun aSentWriteLeavesAStartedLineBeforeItsOutcome() = runTest {
        val h = Harness(this)
        val port = h.sessions.session(lab.id).writes
        port.onSend = { assertEquals(listOf(ActionOutcome.STARTED), h.log.entries.map { it.outcome }, "written before the send") }
        h.gate(lab.id, scale, Confirmation.Implicit()).last()
        val (started, outcome) = h.log.entries
        assertEquals(ActionOutcome.STARTED to ActionOutcome.SUCCEEDED, started.outcome to outcome.outcome)
        assertEquals(started.attempt, outcome.attempt)
        port.onSend = {}
        h.gate(lab.id, scale, Confirmation.Implicit()).last()
        assertEquals(2, h.log.entries.map { it.attempt }.toSet().size, "one attempt per action")
    }

    @Test
    fun aScaleWhoseBodyDisagreesWithItsCountIsRejected() = runTest {
        val h = Harness(this)
        h.openWindow()
        val hidden = scale.revised(replicas = 3, body = """{"spec":{"replicas":0}}""")
        assertIs<WriteProgress.Rejected>(h.gate(prod.id, hidden, Confirmation.Sheet(held = true)).last())
        assertTrue(h.sent().isEmpty())
    }

    @Test
    fun aSendThatNeverAnswersEndsWithAnUnknownOutcomeInsteadOfSendingForEver() = runTest {
        // The send cannot be cancelled, so without a bound a port that hangs pins the write on "Sending". The gate runs
        // in the background and the clock is moved by hand, so a missing bound fails at once instead of hanging the
        // test; the port is released at the end, so nothing outlives it.
        val h = Harness(this)
        val port = Hanging()
        h.sessions.session(lab.id).writes.delegate = port
        val progress = mutableListOf<WriteProgress>()
        val write = backgroundScope.launch { h.gate(lab.id, scale, Confirmation.Implicit()).toList(progress) }
        try {
            advanceTimeBy(SEND_TIMEOUT - 1.seconds)
            runCurrent()
            assertEquals(WriteProgress.Sending, progress.last(), "still waiting just before the bound")
            advanceTimeBy(2.seconds)
            runCurrent()
            // The request may have reached the cluster: neither a success nor a failure.
            assertEquals(WriteProgress.Finished(WriteResult.Unknown(UnknownReason.NO_ANSWER)), progress.last())
            assertTrue(write.isCompleted)
            assertEquals(
                listOf<Pair<ActionOutcome, String?>>(ActionOutcome.STARTED to null, ActionOutcome.UNKNOWN to "NO_ANSWER"),
                h.log.entries.map { it.outcome to it.detail },
                "the outcome line follows, so the STARTED line does not claim the app stopped",
            )
        } finally {
            port.release()
        }
    }

    @Test
    fun aPortThatThrowsStillLeavesAnOutcomeLine() = runTest {
        // Nothing may escape between the STARTED line and its outcome.
        val cases = listOf<Pair<Exception, UnknownReason>>(
            IllegalStateException("a bug in the port") to UnknownReason.SENDER_ERROR,
            // The gate runs without interruption, so a cancellation from below is a client the session closed.
            CancellationException("the client was closed") to UnknownReason.SESSION_CLOSED,
        )
        for ((error, reason) in cases) {
            val h = Harness(this)
            h.sessions.session(lab.id).writes.delegate = object : WritePort {
                override suspend fun send(ticket: WriteTicket): WriteResult = throw error
            }
            assertEquals(WriteProgress.Finished(WriteResult.Unknown(reason)), h.gate(lab.id, scale, Confirmation.Implicit()).last())
            assertEquals(
                listOf<Pair<ActionOutcome, String?>>(ActionOutcome.STARTED to null, ActionOutcome.UNKNOWN to reason.name),
                h.log.entries.map { it.outcome to it.detail },
            )
        }
    }

    /** The action log is on the phone's storage, and a full disk must neither end the app nor lose an answer. */
    @Test
    fun aWriteTheLogCannotRecordFirstIsNotSent() = runTest {
        val h = Harness(this)
        val gate = h.gateOn(FailingLog(ActionOutcome.STARTED, h.log))
        assertEquals(
            WriteProgress.Finished(WriteResult.Failed(KubeFailure.LocalData(saving = true))),
            gate(lab.id, scale, Confirmation.Implicit()).last(),
        )
        assertTrue(h.sent(lab.id).isEmpty(), "a write nobody could find in the log does not go out")
    }

    @Test
    fun anAnswerTheLogCannotRecordIsStillShown() = runTest {
        val h = Harness(this)
        val gate = h.gateOn(FailingLog(ActionOutcome.SUCCEEDED, h.log))
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), gate(lab.id, scale, Confirmation.Implicit()).last())
        assertEquals(listOf(scale), h.sent(lab.id))
        assertEquals(listOf(ActionOutcome.STARTED), h.log.entries.map { it.outcome })
    }

    @Test
    fun aRefusalACancelAndAFailureTheLogCannotRecordStillEndAsWhatTheyAre() = runTest {
        val h = Harness(this)
        h.log.failing = true
        h.openWindow()
        val progress = mutableListOf<WriteProgress>()
        val refused = launch { h.gate(prod.id, deletePod, Confirmation.Sheet(held = true)).toList(progress) }
        advanceTimeBy(3.seconds)
        h.window.close(prod.id)
        refused.join()
        assertEquals(WriteProgress.Refused(Redemption.Reason.WINDOW_CLOSED), progress.last())

        val cancelled = launch { h.gate(lab.id, deletePod, Confirmation.Sheet(held = false)).toList(progress) }
        advanceTimeBy(1.seconds)
        cancelled.cancel()
        cancelled.join()
        assertTrue(cancelled.isCancelled)

        h.sessions.failures[lab.id] = KubeFailure.Timeout
        assertEquals(
            WriteProgress.Finished(WriteResult.Failed(KubeFailure.Timeout)),
            h.gate(lab.id, scale, Confirmation.Implicit()).last(),
        )
        assertTrue(h.sent().isEmpty() && h.sent(lab.id).isEmpty())
    }

    /** A person who set longer times to act gets them; nobody gets less than the guard's five seconds. */
    @Test
    fun theCancelDelayGetsLongerOnRequestAndNeverShorter() = runTest {
        val h = Harness(this)
        suspend fun delayOf(request: ActionRequest, confirmation: Confirmation, wished: Duration): Duration =
            assertIs<WriteProgress.Confirmed>(h.gate(lab.id, request, confirmation, wished).first()).sendsIn
        val sheet = Confirmation.Sheet(held = false)
        assertEquals(5.seconds, delayOf(deletePod, sheet, Duration.ZERO))
        assertEquals(5.seconds, delayOf(deletePod, sheet, 1.seconds))
        assertEquals(5.seconds, delayOf(deletePod, sheet, -Duration.INFINITE))
        assertEquals(30.seconds, delayOf(deletePod, sheet, 30.seconds))
        assertEquals(2.minutes, delayOf(deletePod, sheet, Duration.INFINITE), "the wait has an end")
        assertEquals(Duration.ZERO, delayOf(scale, Confirmation.Implicit(), 30.seconds), "only what waits already waits longer")
        // The permit lives on after the longer wait, so the delete still goes out, and not before.
        val job = launch { h.gate(lab.id, deletePod, sheet, 30.seconds).last() }
        advanceTimeBy(29.seconds)
        assertTrue(h.sent(lab.id).isEmpty())
        job.join()
        assertEquals(listOf(deletePod), h.sent(lab.id))
    }

    /** A log that cannot take a line of [outcome] and hands the others to [log]. */
    private class FailingLog(private val outcome: ActionOutcome, private val log: FakeActionLogStore) : ActionLogStore by log {
        override suspend fun append(entry: ActionLogEntry) {
            check(entry.outcome != outcome) { "The disk is full" }
            log.append(entry)
        }
    }

    /** A port that answers only when [release]d. */
    private class Hanging : WritePort {
        private val answer = CompletableDeferred<WriteResult>()

        override suspend fun send(ticket: WriteTicket): WriteResult = answer.await()

        fun release() {
            answer.complete(WriteResult.Accepted())
        }
    }
}
