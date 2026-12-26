package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class RequestWriteWindowTest {
    private val time = TestTimeSource()
    private val verifier = FakeReauthProofVerifier()
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val clusters = FakeClusterRepository(listOf(prod))
    private val authority = TestWriteAuthority(time, verifier, clusters = clusters)
    private val window = authority.window
    private val prompt = FakeReauthPrompt(verifier)
    private val request = RequestWriteWindow(clusters, prompt, authority.openWriteWindow)

    @Test
    fun aFreshAuthenticationForThisClusterOpensTenMinutes() = runTest {
        val opened = assertIs<WindowRequest.Opened>(request(prod.id))
        assertEquals(listOf<ReauthPurpose>(ReauthPurpose.OpenWriteWindow(prod.id)), prompt.asked)
        assertEquals(10.minutes, opened.window.remaining())
        assertTrue(window.isOpen(prod.id))
    }

    @Test
    fun aDismissedPromptOpensNothing() = runTest {
        prompt.cancel = true
        assertEquals(WindowRequest.Cancelled, request(prod.id))
        assertFalse(window.isOpen(prod.id))
    }

    @Test
    fun aProofForAnotherPurposeOpensNothing() = runTest {
        val wrong = RequestWriteWindow(
            clusters,
            ReauthPrompt { Outcome.Success(verifier.issue(ReauthPurpose.OpenWriteWindow(ClusterId("other")))) },
            authority.openWriteWindow,
        )
        assertEquals(WindowRequest.ProofRejected, wrong(prod.id))
        assertFalse(window.isOpen(prod.id))
    }

    /** The lock closes the prompt: its coroutine is cancelled, which takes the system's prompt down, and no window opens. */
    @Test
    fun aLockWhileThePromptShowsClosesIt() = runTest {
        val showing = CompletableDeferred<Unit>()
        var closed = false
        val waiting = RequestWriteWindow(
            clusters,
            ReauthPrompt {
                showing.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    closed = true
                }
            },
            authority.openWriteWindow,
        )
        val asked = async { waiting(prod.id) }
        showing.await()
        authority.lockApp()
        assertEquals(WindowRequest.Cancelled, asked.await())
        assertTrue(closed)
        assertFalse(window.isOpen(prod.id))
    }

    /** The prompt passes just as the app locks: the proof is issued after the lock, and still opens no window. */
    @Test
    fun anAnswerThatComesAfterTheLockOpensNothing() = runTest {
        val late = RequestWriteWindow(
            clusters,
            ReauthPrompt { purpose ->
                authority.lockApp()
                Outcome.Success(verifier.issue(purpose))
            },
            authority.openWriteWindow,
        )
        assertEquals(WindowRequest.Cancelled, late(prod.id))
        assertFalse(window.isOpen(prod.id))
    }

    @Test
    fun aRemovalWhileThePromptShowsKeepsTheWindowClosed() = runTest {
        val late = RequestWriteWindow(
            clusters,
            ReauthPrompt { purpose ->
                clusters.remove(prod.id)
                Outcome.Success(verifier.issue(purpose))
            },
            authority.openWriteWindow,
        )
        assertEquals(WindowRequest.Cancelled, late(prod.id))
        assertFalse(window.isOpen(prod.id))
    }

    @Test
    fun anUnknownClusterIsNotAsked() = runTest {
        assertEquals(WindowRequest.Failed(KubeFailure.UnknownCluster(ClusterId("gone"))), request(ClusterId("gone")))
        assertTrue(prompt.asked.isEmpty())
    }
}
