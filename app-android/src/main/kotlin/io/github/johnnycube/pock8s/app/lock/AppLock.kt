package io.github.johnnycube.pock8s.app.lock

import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What the shell shows: the lock screen, or the app. */
sealed interface LockState {
    /** [failure] is why the last unlock did not succeed, if it did not. */
    data class Locked(val failure: KubeFailure? = null) : LockState

    data object Unlocking : LockState

    data object Unlocked : LockState
}

/** The events that lock the app, as the platform reports them. Implemented by [AppLock], driven by [LockTriggers]. */
interface LockSignals {
    /** The last activity of the app stopped. */
    fun onBackground()

    /** An activity of the app started again. */
    fun onForeground()

    /** Screen off, device locked: lock at once. */
    fun lockNow()
}

/**
 * The app lock (backlog M2-2, security review "App lock" 1 to 4).
 *
 * - Starts [LockState.Locked] in every new process, so a cold start and a restore after process death show the lock
 *   screen first; the shell composes nothing else until [state] is [LockState.Unlocked].
 * - Unlocks only through `UnlockApp`, which is the vault's BiometricPrompt with a `CryptoObject`: the lock screen and
 *   the vault cannot disagree.
 * - Locks after [backgroundTimeout] in the background on the monotonic clock that counts deep sleep, checked when the
 *   app returns and by a timer while it is away; at once on screen off and device lock.
 * - On lock: the state flips synchronously, before the next frame; then write windows close, `LockApp` disposes every
 *   cluster session and wipes the vault's key material, and [onLock] clears the clipboard and pending re-auth proofs.
 *
 * Call it from the main thread; [scope] runs on the main dispatcher.
 */
class AppLock(
    private val unlockApp: UnlockApp,
    private val lockApp: LockApp,
    vaultState: StateFlow<VaultState>,
    private val writeWindow: WriteWindow,
    private val timeSource: TimeSource.WithComparableMarks,
    private val scope: CoroutineScope,
    private val onLock: suspend () -> Unit,
    val backgroundTimeout: Duration = BACKGROUND_TIMEOUT,
) : LockSignals {
    private val mutableState = MutableStateFlow<LockState>(LockState.Locked())
    val state: StateFlow<LockState> = mutableState.asStateFlow()

    /** Bumped by every lock, so an unlock that finishes after a lock does not undo it. */
    private var epoch = 0L
    private var autoPromptedEpoch = -1L
    private var backgroundSince: ComparableTimeMark? = null
    private var backgroundTimer: Job? = null

    init {
        scope.launch {
            vaultState.collect { vault -> if (vault == VaultState.Locked && mutableState.value == LockState.Unlocked) lockNow() }
        }
    }

    /** Shows the prompt. Ignored while a prompt is already up or the app is unlocked. */
    fun unlock() {
        if (mutableState.value !is LockState.Locked) return
        val started = epoch
        mutableState.value = LockState.Unlocking
        scope.launch {
            val result = unlockApp()
            when {
                started != epoch -> lockApp()
                result is Outcome.Failure -> mutableState.value = LockState.Locked(result.failure)
                else -> mutableState.value = LockState.Unlocked
            }
        }
    }

    /**
     * Prompts once per lock when the lock screen comes to the front, so a cold start asks at once, but a cancelled
     * prompt is not shown again in a loop: after that the user taps unlock.
     */
    fun unlockOnResume() {
        val current = mutableState.value
        if (current is LockState.Locked && current.failure == null && autoPromptedEpoch != epoch) {
            autoPromptedEpoch = epoch
            unlock()
        }
    }

    override fun onBackground() {
        backgroundSince = timeSource.markNow()
        backgroundTimer?.cancel()
        backgroundTimer = scope.launch {
            delay(backgroundTimeout)
            lockNow()
        }
    }

    override fun onForeground() {
        backgroundTimer?.cancel()
        backgroundTimer = null
        val since = backgroundSince ?: return
        backgroundSince = null
        if (since.elapsedNow() >= backgroundTimeout) lockNow()
    }

    override fun lockNow() {
        epoch++
        backgroundTimer?.cancel()
        backgroundTimer = null
        mutableState.value = LockState.Locked()
        writeWindow.closeAll()
        scope.launch {
            lockApp()
            onLock()
        }
    }

    companion object {
        /** Security review, App lock 3. Changing it needs authentication and a minimum (App lock 5), not offered yet. */
        val BACKGROUND_TIMEOUT: Duration = 60.seconds
    }
}
