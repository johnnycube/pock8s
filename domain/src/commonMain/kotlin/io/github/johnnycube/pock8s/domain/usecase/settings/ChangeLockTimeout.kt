package io.github.johnnycube.pock8s.domain.usecase.settings

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.ReauthProofVerifier
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.port.AppSettingsStore
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

sealed interface LockTimeoutDecision {
    data object Saved : LockTimeoutDecision

    /** Prompt for re-authentication for [purpose], then call again with the proof. */
    data class RequiresReauth(val purpose: ReauthPurpose.LengthenLockTimeout) : LockTimeoutDecision

    /** The proof was forged, used, stale or issued for another change. Nothing changed. */
    data object ProofRejected : LockTimeoutDecision

    /** The store could not write the new timeout. The old one stays in force. */
    data class Failed(val failure: KubeFailure) : LockTimeoutDecision
}

/**
 * Changes the app lock's background timeout (security review, App lock 5: a longer timeout needs authentication and
 * has a minimum; the minimum is the choice list itself, which ends at five minutes and has no "never").
 *
 * A shorter timeout only protects more, so it is saved at once. A longer one leaves the app open longer for whoever
 * holds the phone, so it needs a proof of a strong biometric or device credential prompt for exactly this change,
 * from the current timeout to the new one, in the same two steps as the cluster settings: call without a proof; on
 * [LockTimeoutDecision.RequiresReauth] prompt for that purpose and call again with the proof. Every change is written
 * to the security log with before and after, before it is saved; a log that fails stops the change and is reported as
 * [LockTimeoutDecision.Failed]. A store that then cannot write leaves a log entry for a change that did not happen,
 * which errs on the safe side.
 */
@Inject
class ChangeLockTimeout(
    private val store: AppSettingsStore,
    private val verifier: ReauthProofVerifier,
    private val log: SecurityLog,
    private val clock: Clock,
) {
    suspend operator fun invoke(timeout: LockTimeout, proof: ReauthProof? = null): LockTimeoutDecision {
        val current = store.settings.value.lockTimeout
        if (timeout == current) return LockTimeoutDecision.Saved
        if (timeout.duration > current.duration) {
            val purpose = ReauthPurpose.LengthenLockTimeout(current, timeout)
            if (proof == null) return LockTimeoutDecision.RequiresReauth(purpose)
            if (!verifier.redeem(proof, purpose)) return LockTimeoutDecision.ProofRejected
        }
        // Logged before it is saved, as `AuthorizeSecuritySettings` does: a change that cannot be logged must not happen.
        // It is reported like a failed save, not thrown into the caller's scope.
        try {
            log.record(SecurityEvent(clock.now(), SecurityEventKind.LOCK_TIMEOUT_CHANGED, detail = "${current.name} -> ${timeout.name}"))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return LockTimeoutDecision.Failed(KubeFailure.Unexpected(NOT_LOGGED))
        }
        return when (val saved = store.setLockTimeout(timeout)) {
            is Outcome.Success -> LockTimeoutDecision.Saved
            is Outcome.Failure -> LockTimeoutDecision.Failed(saved.failure)
        }
    }

    private companion object {
        /** No exception text: it would not help the user and could name a path. */
        const val NOT_LOGGED = "The change could not be recorded in the security log, so it was not saved"
    }
}
