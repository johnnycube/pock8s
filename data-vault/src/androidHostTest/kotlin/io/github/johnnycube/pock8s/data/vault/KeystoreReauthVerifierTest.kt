package io.github.johnnycube.pock8s.data.vault

import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class KeystoreReauthVerifierTest {
    private val time = TestTime()
    private val authenticator = FakeAuthenticator()
    private val verifier =
        KeystoreReauthVerifier(SoftwareWrappingKey(), authenticator, time, EmptyCoroutineContext, { AuthPrompt("Confirm") })
    private val openProd = ReauthPurpose.OpenWriteWindow(ClusterId("prod"))
    private val openLab = ReauthPurpose.OpenWriteWindow(ClusterId("lab"))

    private suspend fun proof(purpose: ReauthPurpose): ReauthProof = (verifier.authenticate(purpose) as Outcome.Success).value

    @Test
    fun `a proof is redeemed once, for its purpose only`() = runTest {
        val proof = proof(openProd)
        assertTrue(verifier.redeem(proof, openProd))
        assertFalse(verifier.redeem(proof, openProd))

        val other = proof(openProd)
        assertFalse(verifier.redeem(other, openLab))
        assertFalse(verifier.redeem(other, openProd), "a proof offered for the wrong purpose is spent")
    }

    @Test
    fun `a proof expires after 30 seconds on the monotonic clock`() = runTest {
        val fresh = proof(openProd)
        time.advanceBy(30.seconds)
        assertTrue(verifier.redeem(fresh, openProd))

        val stale = proof(openProd)
        time.advanceBy(31.seconds)
        assertFalse(verifier.redeem(stale, openProd))
    }

    @Test
    fun `no proof without a completed prompt`() = runTest {
        authenticator.answer = { AuthResult.Cancelled }
        assertEquals(Outcome.Failure(KubeFailure.AuthenticationCancelled), verifier.authenticate(openProd))
        authenticator.answer = { AuthResult.Failed("lockout") }
        assertEquals(Outcome.Failure(KubeFailure.Unexpected("lockout")), verifier.authenticate(openProd))
    }

    @Test
    fun `proofs it did not issue and proofs from before a lock are rejected`() = runTest {
        val forged = object : ReauthProof {
            override val purpose: ReauthPurpose = openProd
        }
        assertFalse(verifier.redeem(forged, openProd))

        val issued = proof(openProd)
        verifier.revokeAll()
        assertFalse(verifier.redeem(issued, openProd))
    }

    @Test
    fun `a proof says how old it is until it is redeemed or revoked`() = runTest {
        val proof = proof(openProd)
        time.advanceBy(12.seconds)
        assertEquals(12.seconds, verifier.ageOf(proof), "a reveal's two minutes count from the prompt")
        assertTrue(verifier.redeem(proof, openProd))
        assertNull(verifier.ageOf(proof))
        val revoked = proof(openProd)
        verifier.revokeAll()
        assertNull(verifier.ageOf(revoked))
        assertNull(
            verifier.ageOf(object : ReauthProof {
                override val purpose: ReauthPurpose = openProd
            }),
        )
    }

    @Test
    fun `the prompt names the purpose`() = runTest {
        val described = KeystoreReauthVerifier(SoftwareWrappingKey(), authenticator, time, EmptyCoroutineContext, { AuthPrompt("$it") })
        described.authenticate(openLab)
        assertEquals(openLab.toString(), authenticator.prompts.single().title)
    }
}
