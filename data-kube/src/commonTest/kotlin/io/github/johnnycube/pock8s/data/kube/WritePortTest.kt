package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.core.SizeLimit
import io.github.johnnycube.kubekmp.core.TimeoutPhase
import io.github.johnnycube.kubekmp.core.TlsProblem
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.pod
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.PreviewWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The gateway's write adapter behind the domain's gate, against the library's fake client: what a confirmed write
 * puts on the wire, and that nothing goes out without a ticket. Tickets only come from the guard, so the tests reach
 * the adapter through `WriteGate` and `PreviewWrite` like the app does.
 */
class WritePortTest {
    private val pods = GroupVersionResource("", "v1", "pods")
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val deletePod = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "team-a", listOf("web-1"))

    private class Rig(scope: TestScope, lab: ClusterConfig, prod: ClusterConfig) {
        // The lab's: the production adapter refuses every ticket here before it reaches a client.
        val client = serving(lab)
        val time = scope.testScheduler.timeSource
        val clusters = FakeClusterRepository(listOf(lab, prod))
        val authority = TestWriteAuthority(time, sha256 = FakeSha256, clusters = clusters)
        val guard = authority.guard
        val labHolder = ClientHolder { client }
        val port = adapter(lab, labHolder)
        val prodPort = adapter(prod)
        val sessions = FakeClusterSessions(time).apply {
            session(lab.id).writes.delegate = port
            session(prod.id).writes.delegate = prodPort
        }
        val log = FakeActionLogStore()
        val gate = authority.writeGate(clusters, sessions, log, TestTime(), SequentialIds())
        val preview = authority.previewWrite(clusters, sessions, log, TestTime(), SequentialIds())
        private val labWrites = sessions.session(lab.id).writes
        val tickets: List<WriteTicket> get() = labWrites.tickets

        private fun adapter(cluster: ClusterConfig, holder: ClientHolder = ClientHolder { client }) =
            writeChannel(cluster.id, holder, guard, FakeDiscoveryPort(DiscoveryState.Ready(KubeFixtures.CATALOG))).writes

        val writes: List<Verb> get() = client.calls.map { it.verb }.filter { it in WRITE_VERBS }
    }

    /**
     * The adapter claims every ticket with the app's one write authority, the guard its graph gave it. The breaches of the
     * review of 9 December 2026 no longer compile outside `domain` (`CapabilityFenceTest`); built here by the test fixture,
     * the adapter still sends nothing for them, on production: a forged-shaped ticket (no permit, no window), a genuine
     * ticket of a second authority with its own window open and a confirmed delete, and a second gate on the app's own
     * guard whose repository lists production as an open lab cluster (the guard reads its own).
     */
    @Test
    fun aTicketOfASecondAuthoritySendsNothing() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        val forger = TestWriteAuthority(rig.time, sha256 = FakeSha256)
        assertEquals(WriteResult.TicketRefused, rig.prodPort.send(forger.ticket(prod.id, deletePod)))

        val verifier = FakeReauthProofVerifier()
        val second = TestWriteAuthority(rig.time, verifier, FakeSha256, FakeClusterRepository(listOf(prod)))
        assertIs<OpenWriteWindow.Result.Opened>(second.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id))))
        val sessions = FakeClusterSessions(rig.time).apply { session(prod.id).writes.delegate = rig.prodPort }
        val gate = second.writeGate(second.clusters, sessions, FakeActionLogStore(), TestTime(), SequentialIds())
        assertEquals(WriteProgress.Finished(WriteResult.TicketRefused), gate(prod.id, deletePod, Confirmation.Typed("web-1")).last())

        val lowered =
            FakeClusterRepository(
                listOf(prod.copy(profile = prod.profile.copy(environment = Environment.LAB, writePolicy = WritePolicy.OPEN))),
            )
        val rogue = rig.authority.writeGate(lowered, rig.sessions, FakeActionLogStore(), TestTime(), SequentialIds())
        assertEquals(WriteProgress.RequiresWriteWindow, rogue(prod.id, deletePod, Confirmation.Sheet(held = false)).last())
        assertTrue(rig.writes.isEmpty())
        assertTrue(rig.client.calls.isEmpty())
    }

    @Test
    fun aConfirmedDeleteSendsOneDeleteOfThatObject() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        val result = rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last()
        assertEquals(WriteProgress.Finished(WriteResult.Accepted(pending = false)), result)
        val call = rig.client.calls.single { it.verb == Verb.DELETE }
        assertEquals("/api/v1/namespaces/team-a/pods/web-1", call.path)
    }

    @Test
    fun nothingGoesOutToAProductionClusterWithoutItsWindow() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        assertEquals(WriteProgress.RequiresWriteWindow, rig.gate(prod.id, deletePod, Confirmation.Typed("web-1")).last())
        assertEquals(WriteProgress.RequiresWriteWindow, rig.preview(prod.id, deletePod))
        assertTrue(rig.client.calls.isEmpty(), "not even a read: ${rig.client.calls}")
    }

    @Test
    fun aTicketSendsOnce() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last()
        assertEquals(WriteResult.TicketRefused, rig.port.send(rig.tickets.single()))
        assertEquals(listOf(Verb.DELETE), rig.writes)
    }

    /**
     * kube-kmp 0.5.0 sends a write once. A 429 is the write's failure, sent once and told as the server's throttling, not
     * as a generic answer; a connect that fails sends nothing, the ticket's check refuses the client's second attempt, and
     * the write is told as not sent. The action log keeps `TOO_MANY_REQUESTS` and `UNREACHABLE`; nothing was changed.
     */
    @Test
    fun aThrottledWriteIsSentOnceAndAFailedConnectIsNotTriedAgain() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        rig.client.throttleNext(Verb.DELETE)
        val throttled = assertIs<WriteProgress.Finished>(rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last()).result
        // A write's 429 is told as one that changed nothing (`write`), unlike a read's.
        assertEquals(true, assertIs<KubeFailure.TooManyRequests>(assertIs<WriteResult.Failed>(throttled).failure).write)
        assertEquals(listOf(Verb.DELETE), rig.writes, "sent once")
        rig.client.unreachableNext(Verb.DELETE)
        val unreached = assertIs<WriteProgress.Finished>(rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last()).result
        assertEquals(WriteResult.Failed(KubeFailure.Unreachable(nothingSent = true)), unreached)
        assertEquals(listOf(Verb.DELETE), rig.writes, "the failed connect sent nothing, and nothing was tried again")
        assertEquals(1, rig.client.objects(pods).size, "nothing was changed")
        assertEquals(
            listOf("TOO_MANY_REQUESTS", "UNREACHABLE"),
            rig.log.entries.filter { it.outcome == ActionOutcome.FAILED }.map { it.detail },
        )
    }

    @Test
    fun aTicketForAnotherClusterSendsNothing() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        // The lab's session hands its ticket to the production cluster's adapter instead.
        rig.sessions.session(lab.id).writes.delegate = rig.prodPort
        assertEquals(WriteProgress.Finished(WriteResult.TicketRefused), rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last())
        assertTrue(rig.writes.isEmpty())
        assertEquals(WriteResult.TicketRefused, rig.port.send(rig.tickets.single()), "spent by the wrong adapter")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aSessionClosedDuringItsFirstDiscoveryEndsTheWrite() = runTest {
        // Review M-A: a closed session's discovery stays Loading for good; the write must end, not wait on it.
        val rig = Rig(this, lab, prod)
        val holder = ClientHolder { rig.client }
        rig.sessions.session(lab.id).writes.delegate = writeChannel(lab.id, holder, rig.guard).writes
        val write = async { rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last() }
        // Past the delete's five seconds to cancel: the request is on its way and waits for the discovery.
        advanceTimeBy(6.seconds)
        runCurrent()
        assertFalse(write.isCompleted, "waits for the discovery")
        holder.close()
        assertEquals(WriteProgress.Finished(WriteResult.Failed(KubeFailure.SessionClosed)), write.await())
        assertEquals(6_000L, testScheduler.currentTime, "ends with the session, not at a timeout")
        assertTrue(rig.client.calls.isEmpty())
        assertEquals(listOf("STARTED", "FAILED"), rig.log.entries.map { it.outcome.name })
    }

    @Test
    fun aDiscoveryThatNeverFinishesEndsTheWriteAsATimeout() = runTest {
        val rig = Rig(this, lab, prod)
        rig.sessions.session(lab.id).writes.delegate =
            writeChannel(lab.id, ClientHolder { rig.client }, rig.guard).writes
        val result = rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last()
        assertEquals(WriteProgress.Finished(WriteResult.Failed(KubeFailure.Timeout)), result)
        assertTrue(rig.client.calls.isEmpty())
    }

    @Test
    fun aWriteWhoseAnswerMayBeLostHasAnUnknownOutcome() = runTest {
        // Review F1: after the request went out, a lost answer is not a failure. Before it went out, it is.
        val cases = listOf<Pair<Throwable, WriteResult>>(
            KubeException.Transport(TransportFailure.Timeout(TimeoutPhase.READ)) to WriteResult.Unknown(UnknownReason.READ_TIMEOUT),
            KubeException.Transport(TransportFailure.Timeout(TimeoutPhase.REQUEST)) to WriteResult.Unknown(UnknownReason.REQUEST_TIMEOUT),
            KubeException.Api(KubeStatus(code = 504, status = "Failure", reason = "Timeout")) to
                WriteResult.Unknown(UnknownReason.SERVER_TIMEOUT),
            KubeException.Transport(TransportFailure.ConnectionLost) to WriteResult.Unknown(UnknownReason.CONNECTION_LOST),
            // etcd's "request timed out" or "leader changed", a proxy's 502 or 503: the change may be stored (review M1).
            serverError(500) to WriteResult.Unknown(UnknownReason.SERVER_ERROR),
            serverError(502) to WriteResult.Unknown(UnknownReason.SERVER_ERROR),
            serverError(503) to WriteResult.Unknown(UnknownReason.SERVER_ERROR),
            serverError(501) to WriteResult.Failed(KubeFailure.Server(501, "error 501")),
            // Only a success carries a body to read.
            KubeException.Decode("not an object") to WriteResult.Unknown(UnknownReason.UNREADABLE_ANSWER),
            // Something answered after the request went out; what became of the write is not in it.
            KubeException.Transport(TransportFailure.ResponseTooLarge(SizeLimit.BODY, 1)) to
                WriteResult.Unknown(UnknownReason.UNREADABLE_ANSWER),
            KubeException.Transport(TransportFailure.Protocol("bad answer")) to WriteResult.Unknown(UnknownReason.UNREADABLE_ANSWER),
            KubeException.Transport(TransportFailure.RedirectRefused) to WriteResult.Unknown(UnknownReason.UNREADABLE_ANSWER),
            // A handshake that failed sent nothing.
            KubeException.Transport(TransportFailure.Tls(TlsProblem.CERTIFICATE_EXPIRED)) to
                WriteResult.Failed(KubeFailure.TlsUntrusted()),
            // A cancellation from inside the call while the gate itself runs on. kube-kmp's client reports its own close
            // under the call otherwise: aSessionThatClosesWhileTheWriteIsOutLeavesItsOutcomeUnknown.
            CancellationException("cancelled inside the call") to WriteResult.Unknown(UnknownReason.SESSION_CLOSED),
            // A connect that failed or timed out sent nothing: told as not sent, to confirm again (kube-kmp 0.5.0).
            KubeException.Transport(TransportFailure.Timeout(TimeoutPhase.CONNECT)) to
                WriteResult.Failed(KubeFailure.Unreachable(nothingSent = true)),
            KubeException.Transport(TransportFailure.Unreachable) to WriteResult.Failed(KubeFailure.Unreachable(nothingSent = true)),
        )
        for ((error, expected) in cases) {
            val rig = Rig(this, lab, prod)
            rig.client.put(pods, pod("web-1"))
            rig.client.failNext(Verb.DELETE, error)
            assertEquals(WriteProgress.Finished(expected), rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last(), "$error")
            val outcome = rig.log.entries.last()
            val unknown = expected is WriteResult.Unknown
            assertEquals(if (unknown) "UNKNOWN" else "FAILED", outcome.outcome.name, "$error")
            if (expected is WriteResult.Unknown) assertEquals(expected.reason.name, outcome.detail)
        }
    }

    /**
     * kube-kmp's client fails a call its close cut short with `KubeClientClosedException` and `maybeSent` true, after the
     * request may have left (A3 review M2, review F1). The session closes the client on a lock, an eviction or a
     * removal: the outcome is unknown, never "nothing was sent".
     */
    @Test
    fun aSessionThatClosesWhileTheWriteIsOutLeavesItsOutcomeUnknown() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        // Runs inside the patch, after its check allowed it: the session closes the client under the call.
        rig.client.setValidator(pods) {
            rig.labHolder.close()
            throw KubeClientClosedException(maybeSent = true)
        }
        val label = ActionRequest(
            ActionVerb.PATCH,
            GroupKind.POD,
            "team-a",
            listOf("web-1"),
            patchType = PatchType.MERGE,
            body = """{"metadata":{"labels":{"tier":"gold"}}}""",
        )
        assertEquals(
            WriteProgress.Finished(WriteResult.Unknown(UnknownReason.SESSION_CLOSED)),
            rig.gate(lab.id, label, Confirmation.Sheet(held = false)).last(),
        )
        val outcome = rig.log.entries.last()
        assertEquals("UNKNOWN", outcome.outcome.name)
        assertEquals(UnknownReason.SESSION_CLOSED.name, outcome.detail)
    }

    private fun serverError(code: Int) =
        KubeException.Api(KubeStatus(code = code, status = "Failure", reason = "InternalError", message = "error $code"))

    @Test
    fun aDryRunIsSentAsADryRun() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        assertEquals(WriteProgress.Finished(WriteResult.Accepted(pending = false)), rig.preview(lab.id, deletePod))
        val call = rig.client.calls.single { it.verb == Verb.DELETE }
        assertTrue("dryRun=All" in call.path, call.path)
        assertTrue(rig.log.entries.single().dryRun)
    }

    @Test
    fun aPatchCarriesItsTypeAndBody() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        val label = ActionRequest(
            ActionVerb.PATCH,
            GroupKind.POD,
            "team-a",
            listOf("web-1"),
            patchType = PatchType.MERGE,
            body = """{"metadata":{"labels":{"tier":"gold"}}}""",
        )
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), rig.gate(lab.id, label, Confirmation.Sheet(held = false)).last())
        val call = rig.client.calls.single { it.verb == Verb.PATCH }
        assertEquals("/api/v1/namespaces/team-a/pods/web-1?fieldManager=pock8s", call.path)
        assertEquals("application/merge-patch+json", call.contentType)
        assertEquals(label.body, call.body)
    }

    @Test
    fun aCreateMustCreateWhatWasConfirmed() = runTest {
        val rig = Rig(this, lab, prod)
        val other = """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"something-else"}}"""
        val create = ActionRequest(ActionVerb.CREATE, GroupKind.POD, "team-a", listOf("web-2"), body = other)
        // A create is confirmed only on the receipt of its accepted dry run (M4-8 design, finding 2), and this one's dry
        // run is refused by the adapter like its send. A pod's create is T3 (it runs as any ServiceAccount, 0.5 A4a review):
        // the typed name is not enough without the receipt.
        assertEquals(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN), rig.gate(lab.id, create, Confirmation.Typed("web-2")).last())
        val failed = WriteProgress.Finished(WriteResult.Failed(KubeFailure.InvalidName("something-else")))
        assertEquals(failed, rig.preview(lab.id, create))
        assertEquals(failed.result, rig.port.send(rig.authority.ticket(lab.id, create)))
        // A body that is not an object fails before the request, not as an answer that cannot be read.
        val notAnObject = ActionRequest(ActionVerb.CREATE, GroupKind.POD, "team-a", listOf("web-2"), body = "[]")
        assertEquals(
            WriteResult.Failed(KubeFailure.Unexpected("The object to create is not a JSON object")),
            rig.port.send(rig.authority.ticket(lab.id, notAnObject)),
        )
        assertTrue(rig.writes.isEmpty())
    }

    @Test
    fun whatTheAdapterCannotSendYetSendsNothing() = runTest {
        val rig = Rig(this, lab, prod)
        // A shell has a port of its own (`KubeExecPort`); this one does not open it.
        val exec = ExecRequests.request(ExecTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), "web"))
        assertEquals(
            WriteProgress.Finished(WriteResult.Unsupported(ActionVerb.EXEC)),
            rig.gate(lab.id, exec, Confirmation.Implicit()).last(),
        )
        val bulk = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "team-a", listOf("web-1", "web-2"))
        assertEquals(
            WriteProgress.Finished(WriteResult.Unsupported(ActionVerb.DELETE)),
            rig.gate(lab.id, bulk, Confirmation.Typed("2")).last(),
        )
        assertTrue(rig.client.calls.isEmpty())
    }

    @Test
    fun aRefusalOfTheServerIsAFailure() = runTest {
        val rig = Rig(this, lab, prod)
        rig.client.put(pods, pod("web-1"))
        rig.client.failNext(Verb.DELETE, KubeFixtures.apiError(409, reason = "Conflict", message = "conflict"))
        val result = rig.gate(lab.id, deletePod, Confirmation.Typed("web-1")).last()
        assertEquals(KubeFailure.Server(409, "conflict"), ((result as WriteProgress.Finished).result as WriteResult.Failed).failure)
        assertEquals("SERVER_409", rig.log.entries.last().detail)
    }

    private companion object {
        val WRITE_VERBS = setOf(Verb.CREATE, Verb.UPDATE, Verb.PATCH, Verb.DELETE, Verb.DELETE_COLLECTION)
    }
}
