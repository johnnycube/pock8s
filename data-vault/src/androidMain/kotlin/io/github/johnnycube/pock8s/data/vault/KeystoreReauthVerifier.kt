package io.github.johnnycube.pock8s.data.vault

import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.ReauthProofVerifier
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.SecureRandom
import kotlin.coroutines.CoroutineContext
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The only issuer of [ReauthProof]s and their verifier (contract of [ReauthProofVerifier]).
 *
 * [authenticate] shows the strong biometric or device credential prompt for one purpose with the vault key's cipher as
 * `CryptoObject` and issues a proof only if the Keystore then performs one encryption with it: a prompt callback alone
 * proves nothing, the hardware-enforced per-use key does. A proof is bound to its purpose, valid for [validity] on the
 * monotonic clock, redeemable once, and dropped on lock and on every trip to the background ([revokeAll], which the
 * write window calls). The proofs live in one atomic list, so [revokeAll] and [ageOf] answer at once, from any thread.
 */
class KeystoreReauthVerifier(
    private val vaultKey: WrappingKey,
    private val authenticator: UserAuthenticator,
    private val timeSource: TimeSource.WithComparableMarks,
    private val ioContext: CoroutineContext,
    /** The prompt's text for a purpose; it may read what the purpose names (a Secret's cluster code), so it suspends. */
    private val promptFor: suspend (ReauthPurpose) -> AuthPrompt,
    private val validity: Duration = VALIDITY,
) : ReauthProofVerifier {
    private class IssuedProof(override val purpose: ReauthPurpose, val issuedAt: ComparableTimeMark) : ReauthProof {
        /** Names the purpose by a fixed word, as R8 renames its class in the release, and keeps what it names out. */
        override fun toString(): String = "ReauthProof(" + when (purpose) {
            is ReauthPurpose.OpenWriteWindow -> "OpenWriteWindow"
            is ReauthPurpose.ChangeSecuritySettings -> "ChangeSecuritySettings"
            is ReauthPurpose.LengthenLockTimeout -> "LengthenLockTimeout"
            is ReauthPurpose.RevealSecretValues -> "RevealSecretValues"
            is ReauthPurpose.UseClientKey -> "UseClientKey"
        } + ")"
    }

    private val outstanding = MutableStateFlow<List<IssuedProof>>(emptyList())
    private val random = SecureRandom()

    /** Prompts for [purpose]. Fails with `AuthenticationCancelled`, `VaultKeyInvalidated`, `KeystoreUnavailable` or `Unexpected`. */
    suspend fun authenticate(purpose: ReauthPurpose): Outcome<ReauthProof> {
        val cipher = try {
            withContext(ioContext) { vaultKey.encryptCipher() }
        } catch (_: WrappingKeyInvalidatedException) {
            // Also a key that is missing: this never makes one (WrappingKey.encryptCipher).
            return Outcome.Failure(KubeFailure.VaultKeyInvalidated)
        } catch (_: KeystoreUnavailableException) {
            return Outcome.Failure(KubeFailure.KeystoreUnavailable)
        } catch (@Suppress("SwallowedException") e: GeneralSecurityException) {
            // detekt: the keystore refused, and the caller can do nothing with how.
            return Outcome.Failure(KubeFailure.Unexpected("the keystore refused the vault key"))
        }
        val unlocked = when (val result = authenticator.authenticate(promptFor(purpose), cipher)) {
            is AuthResult.Authenticated -> result.cipher
            AuthResult.Cancelled -> return Outcome.Failure(KubeFailure.AuthenticationCancelled)
            AuthResult.NoScreenLock -> return Outcome.Failure(KubeFailure.NoScreenLock)
            AuthResult.TooManyTries -> return Outcome.Failure(KubeFailure.TooManyTries)
            AuthResult.Closed -> return Outcome.Failure(KubeFailure.PromptClosed)
            is AuthResult.Unavailable -> return Outcome.Failure(KubeFailure.Unexpected(result.reason))
            is AuthResult.Failed -> return Outcome.Failure(KubeFailure.Unexpected(result.reason))
        }
        try {
            unlocked.doFinal(ByteArray(CHALLENGE_BYTES).also(random::nextBytes))
        } catch (_: GeneralSecurityException) {
            return Outcome.Failure(KubeFailure.Unexpected("the keystore did not accept the authentication"))
        } catch (_: ProviderException) {
            return Outcome.Failure(KubeFailure.Unexpected("the keystore did not accept the authentication"))
        }
        val proof = IssuedProof(purpose, timeSource.markNow())
        outstanding.update { it + proof }
        return Outcome.Success(proof)
    }

    /**
     * The proof leaves [outstanding] in one compare-and-set on the list read just before (review of R1, N2). Two redeems of
     * one proof race for that set: the list the loser read still holds the proof, the list now stands without it, so its
     * set fails, it reads again, finds the proof gone and returns false; a proof is redeemed once. A [revokeAll] or a new
     * proof between the read and the set changes the list too: the set fails and the loop reads the new list, so a revoked
     * proof is never redeemed after the revocation. The comparison is by equality of the lists; their elements are compared
     * by identity ([IssuedProof] is no data class), so a different list with other proofs never passes for the one read.
     */
    override suspend fun redeem(proof: ReauthProof, purpose: ReauthPurpose): Boolean {
        while (true) {
            val before = outstanding.value
            val issued = before.firstOrNull { it === proof } ?: return false
            if (outstanding.compareAndSet(before, before.filterNot { it === issued })) {
                return issued.purpose == purpose && issued.issuedAt.elapsedNow() <= validity
            }
        }
    }

    override fun ageOf(proof: ReauthProof): Duration? = outstanding.value.firstOrNull { it === proof }?.issuedAt?.elapsedNow()

    /** On lock and on every trip to the background: a proof must not outlive the session it was given in. */
    override fun revokeAll() {
        outstanding.value = emptyList()
    }

    companion object {
        val VALIDITY: Duration = 30.seconds
        private const val CHALLENGE_BYTES = 16
    }
}
