package io.github.johnnycube.pock8s.domain.guard

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome

/** What the user re-authenticated for. A proof is good for exactly one purpose, so it cannot be replayed elsewhere. */
sealed interface ReauthPurpose {
    data class OpenWriteWindow(val cluster: ClusterId) : ReauthPurpose

    /** The prompt names these changes. A proof for one set of changes does not cover another. */
    data class ChangeSecuritySettings(val cluster: ClusterId, val changes: List<SecuritySettingChange>) : ReauthPurpose

    /** A longer app lock timeout leaves the app open longer for whoever holds the phone. */
    data class LengthenLockTimeout(val from: LockTimeout, val to: LockTimeout) : ReauthPurpose
}

/**
 * Evidence that the user just passed a strong biometric or device credential prompt.
 *
 * It is an interface because the prompt is platform code. Anyone can implement it, so the type alone proves
 * nothing: a proof counts only when the [ReauthProofVerifier] that issued it redeems it. A feature that builds
 * its own object gets it rejected.
 */
interface ReauthProof {
    val purpose: ReauthPurpose
}

/**
 * Implemented by the platform biometric adapter, which is also the only place that issues proofs.
 *
 * Contract for [redeem]: true only for a proof this adapter issued after a successful `BIOMETRIC_STRONG` or
 * device credential prompt, for exactly [purpose], within the last 30 seconds on a monotonic clock, and only
 * the first time. Any other call returns false.
 */
fun interface ReauthProofVerifier {
    suspend fun redeem(proof: ReauthProof, purpose: ReauthPurpose): Boolean
}

/**
 * Shows the platform's biometric or device credential prompt for exactly [ReauthPurpose] and issues a proof that the
 * matching [ReauthProofVerifier] redeems once. The port lets a feature answer `RequiresReauth` without seeing the
 * platform: the settings screen asks for a proof, then repeats the change with it.
 */
fun interface ReauthPrompt {
    /** Fails with `AuthenticationCancelled` when the user dismisses the prompt. */
    suspend fun authenticate(purpose: ReauthPurpose): Outcome<ReauthProof>
}

/**
 * Opens a write window. The only way to open one.
 *
 * Call it right after the prompt returned: if the app locks or goes to the background before the window is open, it
 * stays closed ([Result.Interrupted]), even though the proof was good. The proof is checked by the window's own verifier,
 * fixed when the app's graph built it: a caller cannot hand in a verifier that says yes. The constructor is private; the
 * graph injects this use case, and tests get one from `domain-testing`'s `TestWriteAuthority`.
 */
@Inject
class OpenWriteWindow private constructor(private val window: WriteWindow) {
    sealed interface Result {
        data class Opened(val window: OpenWindow) : Result

        /** The proof was forged, used, stale or issued for something else. Prompt again. */
        data object ProofRejected : Result

        /** The app locked or went to the background while the proof was checked. No window opened. */
        data object Interrupted : Result
    }

    suspend operator fun invoke(cluster: ClusterId, proof: ReauthProof): Result {
        val epoch = window.lockEpoch
        if (!window.redeems(proof, ReauthPurpose.OpenWriteWindow(cluster))) return Result.ProofRejected
        return window.open(cluster, epoch)?.let(Result::Opened) ?: Result.Interrupted
    }

    companion object {
        /** The opener of [window], for `domain-testing`'s `TestWriteAuthority` only. */
        @SecondWriteAuthority
        fun forTests(window: WriteWindow): OpenWriteWindow = OpenWriteWindow(window)
    }
}
