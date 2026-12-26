package io.github.johnnycube.pock8s.domain.guard

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlin.time.Duration

/** What the user re-authenticated for. A proof is good for exactly one purpose, so it cannot be replayed elsewhere. */
sealed interface ReauthPurpose {
    data class OpenWriteWindow(val cluster: ClusterId) : ReauthPurpose

    /** The prompt names these changes. A proof for one set of changes does not cover another. */
    data class ChangeSecuritySettings(val cluster: ClusterId, val changes: List<SecuritySettingChange>) : ReauthPurpose

    /** A longer app lock timeout leaves the app open longer for whoever holds the phone. */
    data class LengthenLockTimeout(val from: LockTimeout, val to: LockTimeout) : ReauthPurpose

    /**
     * Lets the key of [cluster]'s client certificate sign again (`ConfirmIdentity`). The Keystore counts the prompt itself;
     * the proof opens nothing and is redeemed by nobody.
     */
    data class UseClientKey(val cluster: ClusterId) : ReauthPurpose

    /**
     * Shows the values of one Secret for a while: [ref] and [uid] name the object the screen read, so a proof for one
     * Secret opens no reveal of another, nor of a Secret made again under the same name. The prompt names the Secret,
     * its namespace and the cluster; the uid is no text for people.
     */
    data class RevealSecretValues(val cluster: ClusterId, val ref: ObjectRef, val uid: String) : ReauthPurpose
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
 * device credential prompt, for exactly [purpose], within the last 30 seconds on a monotonic clock, not revoked since
 * ([revokeAll]), and only the first time. Any other call returns false.
 */
interface ReauthProofVerifier {
    suspend fun redeem(proof: ReauthProof, purpose: ReauthPurpose): Boolean

    /**
     * How long ago the prompt behind [proof] passed, on the verifier's monotonic clock that counts deep sleep, for a proof
     * this verifier issued and has neither redeemed nor revoked; null for any other. A reveal's two minutes count from
     * the prompt, not from the moment the proof is handed in.
     */
    fun ageOf(proof: ReauthProof): Duration?

    /**
     * Drops every proof issued and not yet redeemed. [WriteWindow.closeAll] calls it when the app locks or goes to the
     * background, so a proof made before the trip opens nothing after it: no write window, no reveal, no settings change.
     * A prompt still showing when the trip began (the device credential's screen covers the app) issues its proof after
     * it, so that proof stays good.
     */
    fun revokeAll()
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
 * Call it right after the prompt returned: if the app locks or goes to the background before the window is open, or the
 * cluster is not stored any more, it stays closed ([Result.Interrupted]), even though the proof was good. The proof is
 * checked by the window's own verifier, fixed when the app's graph built it: a caller cannot hand in a verifier that says
 * yes. The constructor is private; the graph injects this use case, and tests get one from `domain-testing`'s
 * `TestWriteAuthority`.
 */
@Inject
class OpenWriteWindow private constructor(private val window: WriteWindow) {
    sealed interface Result {
        data class Opened(val window: OpenWindow) : Result

        /** The proof was forged, used, stale or issued for something else. Prompt again. */
        data object ProofRejected : Result

        /** The app locked or went to the background while the proof was checked, or the cluster was removed. No window is open. */
        data object Interrupted : Result
    }

    suspend operator fun invoke(cluster: ClusterId, proof: ReauthProof): Result {
        val epoch = window.lockEpoch
        if (!window.redeems(proof, ReauthPurpose.OpenWriteWindow(cluster))) return Result.ProofRejected
        val opened = window.open(cluster, epoch) ?: return Result.Interrupted
        // Asked after the opening: a removal that deletes the row later than this closes the window itself, as its last step.
        var stored = false
        try {
            stored = window.knows(cluster)
        } finally {
            if (!stored) window.close(cluster)
        }
        return if (stored) Result.Opened(opened) else Result.Interrupted
    }

    /**
     * Runs [prompt] until it answers or the app locks, and gives null at the lock: the prompt's coroutine is cancelled then,
     * which closes the system's prompt, so it does not stay over the lock screen and no window opens from it. An answer that
     * comes after a lock, before the lock's own news did, counts as the lock too: a proof issued after the lock stays good
     * by design ([ReauthProofVerifier.revokeAll]), and [invoke] reads the lock epoch only once the prompt has returned.
     */
    internal suspend fun <T> unlessLocked(prompt: suspend () -> T): T? {
        val generation = window.lockGeneration
        return coroutineScope {
            val answer = async { prompt() }
            val locked = async { window.lockGenerations.first { it != generation } }
            select<T?> {
                answer.onAwait { it }
                locked.onAwait { null }
            }.also {
                answer.cancel()
                locked.cancel()
            }?.takeIf { window.lockGeneration == generation }
        }
    }

    companion object {
        /** The opener of [window], for `domain-testing`'s `TestWriteAuthority` only. */
        @SecondWriteAuthority
        fun forTests(window: WriteWindow): OpenWriteWindow = OpenWriteWindow(window)
    }
}
