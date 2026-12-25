package io.github.johnnycube.pock8s.app.lock

import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.TimeSource

/** What the shell shows: the lock screen, or the app. */
sealed interface LockState {
    /**
     * [failure] is why the last unlock did not succeed, if it did not. [inARow] counts the unlocks in a row that failed so,
     * this one included: a vault file that keeps giving no answer is offered the reset after a few (`LockFailure.of`).
     * [deviceLocks]: after how many of them the phone was locked, or its screen went off, before the next one. Taps on
     * Unlock between two such locks add nothing. How the phone was unlocked again, in a strong or a weak way, is not known.
     */
    data class Locked(val failure: KubeFailure? = null, val inARow: Int = 1, val deviceLocks: Int = 0) : LockState

    data object Unlocking : LockState

    data object Unlocked : LockState
}

/** The events that lock the app, as the platform reports them. Implemented by [AppLock], driven by [LockTriggers]. */
interface LockSignals {
    /** The last activity of the app stopped. */
    fun onBackground()

    /** An activity of the app started again. */
    fun onForeground()

    /** Whether the app is unlocked now. Only then can a screen-off that arrives with the screen on again add a lock. */
    val unlocked: Boolean

    /**
     * Lock at once. [waitForRefreshes] false, the default, for the screen turning off and a locked device: the vault locks
     * without waiting for an OIDC refresh in flight, and a lock still waiting for one stops waiting, because the device
     * may suspend right away and the wait's timer does not count deep sleep. Also false for a return after the device
     * slept, which stands in for a screen-off lock the frozen app did not hear in time. True for a lock with the screen
     * on: the background timeout and immediately.
     */
    fun lockNow(waitForRefreshes: Boolean = false)

    /**
     * Lock at once on the app's return, for what happened while it was away: the device locked or slept. Like
     * [lockNow] without waiting for refreshes; the lock counts as one that fell due when the app went away, so a request
     * of another app that brought it back waits for the unlock instead of being dropped by it (spec, "Open from another
     * app").
     */
    fun lockOnReturn() = lockNow(waitForRefreshes = false)
}

/**
 * The app lock (spec, "Security model").
 *
 * - Starts [LockState.Locked] in every new process, so a cold start and a restore after process death show the lock
 *   screen first; the shell composes nothing else until [state] is [LockState.Unlocked].
 * - Unlocks only through `UnlockApp`, which is the vault's BiometricPrompt with a `CryptoObject`: the lock screen and
 *   the vault cannot disagree.
 * - Locks after [backgroundTimeout] in the background on the monotonic clock that counts deep sleep, checked when the
 *   app returns and by a timer while it is away; at once on screen off and device lock. On Android 14 and newer a
 *   cached app is frozen: then neither the timer nor the screen-off broadcast runs until the app returns. The timer's
 *   overdue message and the check on return lock before the first frame, and so does a return after the device slept
 *   ([LockTriggers]); a screen-off while the device stayed awake (too short for a sleep, or another app held a
 *   wakelock, as music playing does) locks when its held broadcast arrives, a frame or so later.
 *   Until then the key stays in the frozen process's memory. Immediately locks before Android can freeze the app.
 * - The timeout is the user's choice ([lockTimeout]): immediately, 30 or 60 seconds (the default) or 5 minutes, never
 *   longer. Only the settings screen changes it, so it cannot change while the app is away. Immediately locks on the
 *   background report itself, which `ProcessLifecycleOwner` sends 700 ms after the last activity stopped, so a rotation
 *   does not lock.
 * - One exception: while an interactive login waits for the browser ([pendingLogins], the identity provider's page in
 *   a Custom Tab of the app's own task), the background timeout does not run, because locking would lock the vault
 *   before the tokens arrive and lose the login. The login ends with the tokens stored, a cancel, a failure or its own
 *   time limit (five minutes, up to eight with a longer time to act set on the phone: decision 0007), and the timeout
 *   counts from then if the app is still in the background. The lock keeps that limit itself ([loginTimeout]) on the
 *   clock that counts deep sleep: in a frozen process the login's own timer does not run, so it may still count as
 *   waiting hours later. Screen off and device lock still lock at once; the login then
 *   holds its code and exchanges it only after the unlock, and one whose time runs out first fails with
 *   `VaultLocked`, which the login screen shows after the unlock.
 * - Going to the background closes every write window at once, before any timeout, so a window opened for one task
 *   never waits for whoever picks the phone up next. A port-forward started in a window runs on until the lock, and
 *   stops at the lock's deadline by its own check even when the timer here runs late in deep sleep (`LockApp.dueAt`).
 * - On lock: the state flips synchronously, before the next frame, and OIDC refreshes stop; then write windows close,
 *   `LockApp` disposes every cluster session, closes the pooled connections, gives a refresh already sent up to
 *   `LockApp.REFRESH_WAIT` to store a rotated token (not for screen off and device lock, which also cut a wait that
 *   runs, see [lockNow]) and wipes the vault's key material, and [onLock] takes a sensitive copy off the clipboard if
 *   it is still there (`SensitiveClipboard`) and revokes pending re-auth proofs. [onLock] runs even when `LockApp`
 *   throws or the cleanup is cancelled. The write windows close once more after it, so a proof redeemed before the
 *   revoke cannot leave a window open.
 *   An unlock waits until that cleanup is done, so a lock never takes effect after the unlock that followed it.
 *
 * - A lock closes a prompt that is still open, and the lock screen prompts by itself only when [canPrompt] says the
 *   screen is on and the device unlocked. Otherwise a prompt started as the screen turned off waited, holding the
 *   vault, until the user came back, and the next unlock failed behind it.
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
    private val pendingLogins: StateFlow<Int> = MutableStateFlow(0),
    private val lockTimeout: () -> LockTimeout = { LockTimeout.DEFAULT },
    private val canPrompt: () -> Boolean = { true },
    /**
     * Told synchronously when a lock begins, with the moment it fell due: now, or earlier for a lock the app's return
     * found overdue. The waiting request of another app drops itself by it (`ClusterOpenRequests`).
     */
    private val onLockBegins: (dueAt: ComparableTimeMark) -> Unit = {},
    /** Told when an unlock succeeded and the app shows its content. */
    private val onUnlocked: () -> Unit = {},
    /** Told on every trip to the background: a waiting request of another app asks first from then on. */
    private val onBackgrounded: () -> Unit = {},
    /**
     * Told when the unlock prompt closed, whatever the outcome, a close by a lock included: the prompt held the window's
     * focus, and a clipboard clear that was refused under it is tried again (`SensitiveClipboard.retryDueClear`).
     */
    private val onPromptClosed: () -> Unit = {},
    /**
     * Runs after every unlock, once the app shows; a lock cancels it. Once `DatabaseGate` has opened the database, the vault
     * loses the credentials that an import the end of the process cut off left without a cluster (`SweepAfterUnlock`).
     */
    private val afterUnlock: suspend () -> Unit = {},
    /** Told when the phone was locked or its screen went off, also while the app is locked already. */
    private val onDeviceLocked: () -> Unit = {},
    /** Starts the vault over (`ResetVault`), for [resetVault]. */
    private val resetVaultUseCase: suspend () -> Outcome<Unit> = { Outcome.Failure(KubeFailure.Unexpected("no reset wired")) },
    /**
     * How long the login that started last may hold off the background timeout: its own time limit, asked as [pendingLogins]
     * rises (`PendingLogins.newestLimit`), so the lock and the login can never count different times.
     */
    private val loginTimeout: () -> Duration = { PendingLogins.LONGEST },
) : LockSignals {
    private val mutableState = MutableStateFlow<LockState>(LockState.Locked())
    val state: StateFlow<LockState> = mutableState.asStateFlow()

    /** Whether [action], a function of one certain object, is what follows an unlock; for the app's graph test. */
    internal fun runsAfterUnlock(action: suspend () -> Unit): Boolean = afterUnlock == action

    /** The time the login that started last has, as the lock counts it; for the app's graph test. */
    internal val loginLimit: Duration get() = loginTimeout()

    override val unlocked: Boolean get() = mutableState.value == LockState.Unlocked

    /** How long the app may stay in the background now. */
    val backgroundTimeout: Duration get() = lockTimeout().duration

    /** Bumped by every lock, so an unlock that finishes after a lock does not undo it. */
    private var epoch = 0L
    private var autoPromptedEpoch = -1L
    private var backgroundSince: ComparableTimeMark? = null
    private var backgroundTimer: Job? = null

    /** The logins that waited when last looked, and when the last of them is over by its own time limit. */
    private var loginsSeen = 0
    private var loginDeadline: ComparableTimeMark? = null

    /**
     * When the lock that holds fell due, until the next unlock. A lock found on the app's return while it is locked
     * already is no new lock: it reports this time, so a request that brought the app back is not dropped by a lock
     * older than it (the timer or Immediately locked the app while it was away, then the device slept).
     */
    private var lockedSince: ComparableTimeMark? = null

    /** The cleanup of the last lock. An unlock waits for it: the vault's lock must never land after the unlock. */
    private var lockCleanup: Job? = null

    /** Whether the last lock waits for OIDC refreshes in flight; an unlock that a lock overtook locks the same way. */
    private var lastLockWaits = true

    /** The open prompt, if any. A lock closes it: a prompt from before the lock must not hold the vault. */
    private var unlockJob: Job? = null

    /** The reset that runs, if any. Nothing cancels it, a lock included: `ResetVault` must finish once begun. */
    private var resetJob: Job? = null

    /** The unlocks in a row that failed with the same failure, and that failure. A lock in between does not end the row. */
    private var lastFailure: KubeFailure? = null
    private var failuresInARow = 0

    /** The locks of the phone within [failuresInARow] that a failure followed, and whether one came since the last failure. */
    private var deviceLocksInRow = 0
    private var deviceLockedSinceFailure = false

    init {
        scope.launch {
            vaultState.collect { vault -> if (vault == VaultState.Locked && mutableState.value == LockState.Unlocked) lockNow() }
        }
        scope.launch {
            pendingLogins.collect { if (loginsChanged() && backgroundSince != null) startTimer() }
        }
    }

    /** Shows the prompt. Ignored while a prompt is already up or the app is unlocked. */
    fun unlock() {
        if (mutableState.value !is LockState.Locked) return
        val started = epoch
        mutableState.value = LockState.Unlocking
        val cleanup = lockCleanup
        unlockJob = scope.launch {
            // The vault's unlock holds its mutex through the prompt; a lock still closing sessions would wait behind it,
            // lock the vault right after the fingerprint and ask a second time.
            cleanup?.join()
            val result = try {
                unlockApp()
            } finally {
                onPromptClosed()
            }
            when {
                started != epoch -> lockApp(lastLockWaits)
                result is Outcome.Failure -> mutableState.value = failedAgain(result.failure)
                else -> {
                    lastFailure = null
                    failuresInARow = 0
                    mutableState.value = LockState.Unlocked
                    lockedSince = null
                    onUnlocked()
                    afterUnlock()
                }
            }
        }
    }

    /**
     * Prompts once per lock when the lock screen comes to the front, so a cold start asks at once, but a cancelled
     * prompt is not shown again in a loop: after that the user taps unlock.
     */
    fun unlockOnResume() {
        val current = mutableState.value
        // Not while the screen is off or the device's lock screen covers the app: the lock screen can be composed in
        // that moment (the screen-off lock), and a prompt nobody sees stays open until the user comes back.
        if (!canPrompt()) return
        if (current is LockState.Locked && current.failure == null && autoPromptedEpoch != epoch) {
            autoPromptedEpoch = epoch
            unlock()
        }
    }

    /**
     * Starts the vault over from the lock screen, then asks for an unlock, which makes an empty vault. It runs in [scope],
     * not in the lock screen's composition, so a rotation does not cut it off, and it waits for the cleanup of the last
     * lock, as an unlock does. A lock that comes while it runs keeps its own lock screen and prompt; a reset that fails
     * shows its failure, and the lock screen offers the reset again. Ignored unless the app is locked and no reset
     * runs.
     */
    fun resetVault() {
        if (mutableState.value !is LockState.Locked || resetJob?.isActive == true) return
        val started = epoch
        // The lock's one prompt of its own is the one after the reset.
        autoPromptedEpoch = epoch
        mutableState.value = LockState.Unlocking
        val cleanup = lockCleanup
        resetJob = scope.launch {
            cleanup?.join()
            val result = resetVaultUseCase()
            // The reset changed what the vault is: a row of failures from before it ends here, also under a lock that came.
            lastFailure = null
            failuresInARow = 0
            if (started != epoch) return@launch
            mutableState.value = if (result is Outcome.Failure) failedAgain(result.failure) else LockState.Locked()
            if (result is Outcome.Success) unlock()
        }
    }

    private fun failedAgain(failure: KubeFailure): LockState.Locked {
        failuresInARow = if (failure == lastFailure) failuresInARow + 1 else 1
        deviceLocksInRow = if (failuresInARow == 1) 0 else deviceLocksInRow + (if (deviceLockedSinceFailure) 1 else 0)
        deviceLockedSinceFailure = false
        lastFailure = failure
        return LockState.Locked(failure, failuresInARow, deviceLocksInRow)
    }

    override fun onBackground() {
        // Spec, "Production guard rails": a write window never outlives the app's trip to the background, even a short
        // one that keeps the app unlocked, and also not during a login in the browser.
        writeWindow.closeAll()
        onBackgrounded()
        loginsChanged()
        backgroundSince = timeSource.markNow()
        startTimer()
    }

    override fun onForeground() {
        backgroundTimer?.cancel()
        backgroundTimer = null
        lockApp.dueAt(null)
        loginsChanged()
        val since = backgroundSince ?: return
        backgroundSince = null
        if (loginPending) return
        val due = since + backgroundTimeout
        if (due.hasPassedNow()) lock(waitForRefreshes = true, dueAt = due, onReturn = true)
    }

    /** Whether a login waits that has not run out of its own time. */
    private val loginPending: Boolean get() = loginsSeen > 0 && loginDeadline?.hasPassedNow() == false

    /**
     * Takes in how many logins wait now; true if that changed. A login that started gets its deadline. For one that
     * ended, or ran out of its time without a word, the time in the background counts from its end: now, or its
     * deadline if that has passed.
     */
    private fun loginsChanged(): Boolean {
        val logins = pendingLogins.value
        val before = loginsSeen
        val now = timeSource.markNow()
        val deadline = loginDeadline
        if (before > 0 && deadline != null && (logins == 0 || deadline <= now)) {
            backgroundSince = backgroundSince?.let { maxOf(it, minOf(deadline, now)) }
        }
        if (logins > before) {
            // A login that waits already may have the longer time: it keeps it.
            val own = now + loginTimeout()
            loginDeadline = if (before > 0 && deadline != null) maxOf(deadline, own) else own
        }
        loginsSeen = logins
        return logins != before
    }

    /** Locks after [backgroundTimeout], counted from [backgroundSince] or, while a login waits, from its deadline. */
    private fun startTimer() {
        backgroundTimer?.cancel()
        backgroundTimer = null
        val since = backgroundSince ?: return
        val from = loginDeadline?.takeIf { loginPending }?.let { maxOf(since, it) } ?: since
        val due = from + backgroundTimeout
        if (due.hasPassedNow()) {
            lock(waitForRefreshes = true, dueAt = due, onReturn = true)
            return
        }
        // The forwards check the deadline themselves on the clock that counts deep sleep; the timer below may run late.
        lockApp.dueAt(due)
        val left = due - timeSource.markNow()
        backgroundTimer = scope.launch {
            delay(left)
            lock(waitForRefreshes = true, dueAt = due, onReturn = true)
        }
    }

    override fun lockNow(waitForRefreshes: Boolean) = lock(waitForRefreshes, dueAt = timeSource.markNow())

    // In place of onForeground, so backgroundSince still says when the app went away; the lock fell due after that. Locked
    // already, the lock that holds says it (backgroundSince is null then).
    override fun lockOnReturn() = lock(waitForRefreshes = false, dueAt = backgroundSince ?: timeSource.markNow(), onReturn = true)

    /**
     * [onReturn]: a lock of the background timeout, its timer included, or of the app's return; while the app is locked
     * already it reports when the lock that holds fell due. Screen off and device lock are new locks whenever they come.
     */
    private fun lock(waitForRefreshes: Boolean, dueAt: ComparableTimeMark, onReturn: Boolean = false) {
        val holding = lockedSince?.takeIf { onReturn && mutableState.value != LockState.Unlocked }
        val due = holding?.let { minOf(it, dueAt) } ?: dueAt
        // In the same frame as the lock screen: no OIDC refresh starts from now on. Then a lock still waiting for a
        // refresh, say a background timeout when the power button is pressed, locks the vault now.
        lockApp.begin()
        if (!waitForRefreshes) {
            lockApp.stopWaiting()
            // The screen went off, or the phone was found locked: what the lock of the phone can cure is tried anew after it.
            deviceLockedSinceFailure = true
            onDeviceLocked()
        }
        lastLockWaits = waitForRefreshes
        epoch++
        unlockJob?.cancel()
        unlockJob = null
        backgroundTimer?.cancel()
        backgroundTimer = null
        lockApp.dueAt(null)
        // Locked already: coming back must not lock a second time, which would bump the epoch and undo an unlock.
        backgroundSince = null
        mutableState.value = LockState.Locked()
        lockedSince = due
        onLockBegins(due)
        writeWindow.closeAll()
        val previous = lockCleanup
        lockCleanup = scope.launch {
            previous?.join()
            try {
                lockApp(waitForRefreshes)
            } finally {
                withContext(NonCancellable) {
                    onLock()
                    // The first closeAll revoked every proof issued before the lock. A proof issued after it (a prompt
                    // that was still showing when the lock began) reads the new epoch and can open a window while the
                    // cleanup runs; this one closes it, so the lock ends with every window closed.
                    writeWindow.closeAll()
                }
            }
        }
    }
}
