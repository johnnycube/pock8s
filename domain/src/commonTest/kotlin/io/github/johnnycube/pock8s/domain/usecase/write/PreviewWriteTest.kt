package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.WritePort
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PreviewWriteTest {
    private val time = TestTime()
    private val verifier = FakeReauthProofVerifier()
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, FakeClusterRepository(listOf(prod)))
    private val window = authority.window
    private val guard = authority.guard
    private val sessions = FakeClusterSessions(time)
    private val log = FakeActionLogStore()
    private val preview = authority.previewWrite(authority.clusters, sessions, log, time, SequentialIds())
    private val deleteNamespace = ActionRequest(ActionVerb.DELETE, GroupKind.NAMESPACE, null, listOf("shop"))

    @Test
    fun aDryRunOnProductionNeedsTheWindowToo() = runTest {
        assertEquals(WriteProgress.RequiresWriteWindow, preview(prod.id, deleteNamespace))
        assertTrue(sessions.session(prod.id).writes.dryRuns.isEmpty())
    }

    @Test
    fun aDryRunSendsADryRunTicketWithoutConfirmationAndIsLogged() = runTest {
        authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id)))
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), preview(prod.id, deleteNamespace))
        val port = sessions.session(prod.id).writes
        assertEquals(listOf(deleteNamespace), port.dryRuns)
        assertTrue(port.sent.isEmpty(), "a dry run is never a real write")
        val entry = log.entries.single()
        assertTrue(entry.dryRun)
        assertEquals(ActionOutcome.SUCCEEDED, entry.outcome)
    }

    @Test
    fun readsHaveNoDryRun() = runTest {
        assertIs<WriteProgress.Rejected>(preview(prod.id, ActionRequest(ActionVerb.LOGS, GroupKind.POD, "shop", listOf("api-1"))))
    }

    @Test
    fun execHasNoDryRunBecauseItWouldBeARealOne() = runTest {
        authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id)))
        val exec = ActionRequest(ActionVerb.EXEC, GroupKind.POD, "shop", listOf("api-1"))
        assertIs<WriteProgress.Rejected>(preview(prod.id, exec))
        val port = sessions.session(prod.id).writes
        assertTrue(port.tickets.isEmpty() && port.sent.isEmpty())
        assertTrue(log.entries.isEmpty())
    }

    /** Review M13: a dry run changes nothing, so its answer counts also when the phone's storage cannot take the line. */
    @Test
    fun aDryRunTheLogCannotRecordStillAnswers() = runTest {
        authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id)))
        log.failing = true
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), preview(prod.id, deleteNamespace))
        sessions.failures[prod.id] = KubeFailure.Timeout
        assertEquals(WriteProgress.Finished(WriteResult.Failed(KubeFailure.Timeout)), preview(prod.id, deleteNamespace))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aDryRunThatNeverAnswersEndsWithAnUnknownOutcome() = runTest {
        authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id)))
        val answer = CompletableDeferred<WriteResult>()
        sessions.session(prod.id).writes.delegate = object : WritePort {
            override suspend fun send(ticket: WriteTicket): WriteResult = answer.await()
        }
        // In the background with a hand-moved clock, so a missing bound fails the test instead of hanging it (review F2).
        val dryRun = backgroundScope.async { preview(prod.id, deleteNamespace) }
        try {
            advanceTimeBy(SEND_TIMEOUT + 1.seconds)
            runCurrent()
            assertTrue(dryRun.isCompleted, "the bound ends the dry run")
            assertEquals(WriteProgress.Finished(WriteResult.Unknown(UnknownReason.NO_ANSWER)), dryRun.await())
            assertEquals(ActionOutcome.UNKNOWN to "NO_ANSWER", log.entries.single().let { it.outcome to it.detail })
        } finally {
            answer.complete(WriteResult.Accepted())
        }
    }
}
