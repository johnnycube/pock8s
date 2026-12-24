package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.oidc.OidcIdentity
import io.github.johnnycube.kubekmp.auth.oidc.RefreshResult
import io.github.johnnycube.kubekmp.auth.oidc.TokenEndpoint
import io.github.johnnycube.kubekmp.auth.oidc.TokenResponse
import io.github.johnnycube.kubekmp.core.Secret
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The gateway's side of the lock waiting for token refreshes: what counts as a refresh in flight, and what a stopped
 * gate refuses.
 */
class RefreshGateTest {
    private val identity = OidcIdentity("https://login.example.com/realms/ops", "kubernetes", setOf("openid"))
    private var sent = 0
    private val answer = CompletableDeferred<RefreshResult>()
    private val provider = TokenEndpoint { _, _ ->
        sent++
        answer.await()
    }

    /**
     * The library reads the tokens, then sends the refresh. A lock that begins between the two refuses the send: the
     * provider never sees the refresh token, so nothing can be rotated away.
     */
    @Test
    fun aStoppedGateSendsNothingAndReadsNothing() = runTest {
        val gate = RefreshGate()
        gate.stop()
        assertIs<RefreshResult.TransientFailure>(gate.endpoint(provider).refresh(identity, Secret("refresh-1")))
        assertEquals(0, sent)
        assertEquals(KubeFailure.VaultLocked, assertFailsWith<KubeFailureException> { gate.checkReadable() }.failure)
        gate.awaitInFlight()

        gate.resume()
        gate.checkReadable()
    }

    /** A rotated answer is in flight until the token store saved it; the lock's wait ends with the save. */
    @Test
    fun aRefreshIsInFlightUntilItsTokensAreStored() = runTest {
        val gate = RefreshGate()
        val refresh = async { gate.endpoint(provider).refresh(identity, Secret("refresh-1")) }
        runCurrent()
        gate.stop()
        val wait = launch { gate.awaitInFlight() }
        answer.complete(RefreshResult.Success(TokenResponse(Secret("id"), Secret("refresh-2"))))
        runCurrent()
        assertIs<RefreshResult.Success>(refresh.await())
        assertFalse(wait.isCompleted, "the answer is not stored yet")
        gate.settled(identity.key)
        runCurrent()
        assertTrue(wait.isCompleted)
    }

    /** An answer that leaves nothing to store settles at once. */
    @Test
    fun aTransientFailureSettlesByItself() = runTest {
        val gate = RefreshGate()
        val transient = TokenEndpoint { _, _ -> RefreshResult.TransientFailure(null) }
        gate.endpoint(transient).refresh(identity, Secret("refresh-1"))
        gate.stop()
        assertNotNull(withTimeoutOrNull(1.seconds) { gate.awaitInFlight() }, "nothing left in flight")
    }

    /** A send that throws, a timeout of the library included, settles at once. */
    @Test
    fun aSendThatThrowsSettlesByItself() = runTest {
        val gate = RefreshGate()
        val failing = TokenEndpoint { _, _ -> throw IllegalStateException("no route") }
        assertFailsWith<IllegalStateException> { gate.endpoint(failing).refresh(identity, Secret("refresh-1")) }
        gate.stop()
        assertNotNull(withTimeoutOrNull(1.seconds) { gate.awaitInFlight() }, "nothing left in flight")
    }

    /** The screen went off while a lock waits: the wait ends at once and no later one waits for that refresh. */
    @Test
    fun abandonEndsARunningWait() = runTest {
        val gate = RefreshGate()
        launch { gate.endpoint(provider).refresh(identity, Secret("refresh-1")) }
        runCurrent()
        gate.stop()
        val wait = launch { gate.awaitInFlight() }
        runCurrent()
        assertFalse(wait.isCompleted)
        gate.abandon()
        runCurrent()
        assertTrue(wait.isCompleted)
        gate.awaitInFlight()
        answer.complete(RefreshResult.TransientFailure(null))
    }

    /** A wait cut at the lock's bound abandons the refresh: the next lock does not wait for it again. */
    @Test
    fun anAbandonedRefreshIsNotWaitedForAgain() = runTest {
        val gate = RefreshGate()
        launch { gate.endpoint(provider).refresh(identity, Secret("refresh-1")) }
        runCurrent()
        gate.stop()
        assertNull(withTimeoutOrNull(3.seconds) { gate.awaitInFlight() })
        gate.awaitInFlight()
        answer.complete(RefreshResult.TransientFailure(null))
    }
}
