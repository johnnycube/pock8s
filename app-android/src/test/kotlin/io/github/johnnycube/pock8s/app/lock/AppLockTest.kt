package io.github.johnnycube.pock8s.app.lock

import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AppLockTest {
    private val time = TestTime()
    private val vault = FakeCredentialVault(unlocked = false)
    private val sessions = FakeClusterSessions()
    private val verifier = FakeReauthProofVerifier()
    private val authority = TestWriteAuthority(time, verifier, clusters = FakeClusterRepository(listOf(Fixtures.cluster(id = "prod"))))
    private val writeWindow = authority.window
    private val pendingLogins = MutableStateFlow(0)
    private var onLockCalls = 0
    private var promptsClosed = 0
    private val refreshes = FakeTokenRefreshes()

    private fun TestScope.appLock(vault: CredentialVault = this@AppLockTest.vault, afterUnlock: suspend () -> Unit = {}) = AppLock(
        unlockApp = UnlockApp(vault, sessions, refreshes),
        lockApp = LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, refreshes),
        vaultState = vault.state,
        writeWindow = writeWindow,
        timeSource = time,
        scope = backgroundScope,
        onLock = { onLockCalls++ },
        pendingLogins = pendingLogins,
        onPromptClosed = { promptsClosed++ },
        afterUnlock = afterUnlock,
    )

    private fun TestScope.unlocked(): AppLock = appLock().also {
        it.unlock()
        runCurrent()
        assertEquals(LockState.Unlocked, it.state.value)
    }

    @Test
    fun `every new process starts locked`() = runTest {
        assertEquals(LockState.Locked(), appLock().state.value)
    }

    @Test
    fun `unlocking goes through the vault and reports why it failed`() = runTest {
        val lock = appLock()
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Locked(KubeFailure.AuthenticationCancelled), lock.state.value)

        vault.unlockResult = Outcome.Success(Unit)
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)
        assertEquals(VaultState.Unlocked, vault.state.value)
    }

    /**
     * The unlock prompt holds the window's focus, and a clipboard clear refused under it is tried again when it closes,
     * whatever the outcome: unlocked, cancelled, failed, or closed by a lock.
     */
    @Test
    fun `every close of the unlock prompt is told`() = runTest {
        val lock = appLock()
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        lock.unlock()
        runCurrent()
        assertEquals(1, promptsClosed, "cancelled")

        vault.unlockResult = Outcome.Failure(KubeFailure.Unexpected("lockout"))
        lock.unlock()
        runCurrent()
        assertEquals(2, promptsClosed, "failed")

        vault.unlockResult = Outcome.Success(Unit)
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)
        assertEquals(3, promptsClosed, "unlocked")
    }

    @Test
    fun `a prompt the lock closes is told too`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slowVault = object : CredentialVault by vault {
            override suspend fun unlock(): Outcome<Unit> {
                gate.await()
                return vault.unlock()
            }
        }
        val lock = appLock(slowVault)
        lock.unlock()
        runCurrent()
        assertEquals(0, promptsClosed, "still up")
        lock.lockNow()
        runCurrent()
        assertEquals(1, promptsClosed)
    }

    @Test
    fun `a short trip to the background keeps the app unlocked`() = runTest {
        val lock = unlocked()
        lock.onBackground()
        time.advanceBy(59.seconds)
        advanceTimeBy(59.seconds)
        lock.onForeground()
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)
        advanceTimeBy(10.seconds)
        assertEquals(LockState.Unlocked, lock.state.value, "the timer stops when the app returns")
    }

    @Test
    fun `60 seconds in the background lock when the app returns, even if the timer never ran`() = runTest {
        val lock = unlocked()
        lock.onBackground()
        // The process was frozen: the coroutine timer did not fire, but the monotonic clock moved on.
        time.advanceBy(60.seconds)
        lock.onForeground()
        assertEquals(LockState.Locked(), lock.state.value, "locked before the next frame")
        runCurrent()
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(1, sessions.disposeAllCount)
    }

    @Test
    fun `the timer locks while the app stays in the background`() = runTest {
        val lock = unlocked()
        lock.onBackground()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(LockState.Locked(), lock.state.value)
        assertEquals(VaultState.Locked, vault.state.value)
    }

    /** Regression after 0.1.0: a login that took over a minute in the browser was lost to the lock. */
    @Test
    fun `a login in the browser keeps the background timeout from locking`() = runTest {
        val lock = unlocked()
        pendingLogins.value = 1
        lock.onBackground()
        time.advanceBy(4.minutes)
        advanceTimeBy(4.minutes)
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)
        assertEquals(VaultState.Unlocked, vault.state.value, "the tokens can still be stored")
        lock.onForeground()
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value, "also when the process was frozen and only the clock moved")
    }

    @Test
    fun `the background timeout counts from the end of a login that ends in the background`() = runTest {
        val lock = unlocked()
        pendingLogins.value = 1
        lock.onBackground()
        time.advanceBy(3.minutes)
        advanceTimeBy(3.minutes)
        pendingLogins.value = 0
        runCurrent()
        advanceTimeBy(59.seconds)
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(LockState.Locked(), lock.state.value)
    }

    @Test
    fun `screen off and device lock still lock at once during a login`() = runTest {
        val lock = unlocked()
        pendingLogins.value = 1
        lock.onBackground()
        lock.lockNow()
        runCurrent()
        assertEquals(LockState.Locked(), lock.state.value)
        assertEquals(VaultState.Locked, vault.state.value)
    }

    @Test
    fun `nothing reopens a session until the unlock`() = runTest {
        val lock = unlocked()
        lock.lockNow()
        runCurrent()
        assertTrue(sessions.suspended)
        lock.unlock()
        runCurrent()
        assertEquals(false, sessions.suspended)
    }

    @Test
    fun `locking closes write windows, sessions, the vault, clipboard and proofs`() = runTest {
        val lock = unlocked()
        val prod = ClusterId("prod")
        authority.openWriteWindow(prod, verifier.issue(ReauthPurpose.OpenWriteWindow(prod)))
        sessions.open(prod)
        val session = sessions.session(prod)
        assertTrue(writeWindow.isOpen(prod))

        lock.lockNow()
        runCurrent()

        assertEquals(false, writeWindow.isOpen(prod))
        assertTrue(session.closed)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(1, onLockCalls)
    }

    @Test
    fun `a proof from before the lock opens no window during the lock's cleanup`() = runTest {
        val prod = ClusterId("prod")
        val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(prod))
        var openedDuringCleanup = false
        val lock = AppLock(
            UnlockApp(vault, sessions, FakeTokenRefreshes()),
            LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vault.state,
            writeWindow,
            time,
            backgroundScope,
            onLock = {
                // The proof is offered while the cleanup runs. The lock's closeAll revoked it already, before onLock
                // revokes the verifier's proofs once more.
                openedDuringCleanup = authority.openWriteWindow(prod, proof) is OpenWriteWindow.Result.Opened
            },
        )
        lock.unlock()
        runCurrent()

        lock.lockNow()
        runCurrent()

        assertFalse(openedDuringCleanup)
        assertEquals(false, writeWindow.isOpen(prod))
    }

    @Test
    fun `a proof issued after the lock began and redeemed during its cleanup leaves no window open`() = runTest {
        // A prompt still showing when the lock began issues its proof after the first closeAll, so the revocation did
        // not reach it, and the open reads the new epoch. The lock's final closeAll ends it.
        val prod = ClusterId("prod")
        var openedDuringCleanup = false
        val lock = AppLock(
            UnlockApp(vault, sessions, FakeTokenRefreshes()),
            LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vault.state,
            writeWindow,
            time,
            backgroundScope,
            onLock = {
                val late = verifier.issue(ReauthPurpose.OpenWriteWindow(prod))
                openedDuringCleanup = authority.openWriteWindow(prod, late) is OpenWriteWindow.Result.Opened
            },
        )
        lock.unlock()
        runCurrent()

        lock.lockNow()
        runCurrent()

        assertTrue(openedDuringCleanup, "the window opened while the cleanup ran")
        assertEquals(false, writeWindow.isOpen(prod), "the lock ended with it closed")
    }

    @Test
    fun `going to the background closes write windows at once, also during a login`() = runTest {
        val lock = unlocked()
        val prod = ClusterId("prod")
        pendingLogins.value = 1
        authority.openWriteWindow(prod, verifier.issue(ReauthPurpose.OpenWriteWindow(prod)))
        assertTrue(writeWindow.isOpen(prod))

        lock.onBackground()
        lock.onForeground()
        runCurrent()

        assertEquals(LockState.Unlocked, lock.state.value)
        assertEquals(false, writeWindow.isOpen(prod))
    }

    @Test
    fun `an unlock that finishes after a lock does not unlock the app`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slowVault = object : CredentialVault by vault {
            override suspend fun unlock(): Outcome<Unit> {
                gate.await()
                return vault.unlock()
            }
        }
        val lock = AppLock(
            UnlockApp(slowVault, sessions, FakeTokenRefreshes()),
            LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vault.state,
            writeWindow,
            time,
            backgroundScope,
            {},
        )
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Unlocking, lock.state.value)
        lock.lockNow()
        gate.complete(Unit)
        runCurrent()
        assertEquals(LockState.Locked(), lock.state.value)
        assertEquals(VaultState.Locked, vault.state.value)
    }

    /**
     * A lock that is still closing the cluster sessions when the user unlocks must not lock the vault after the unlock:
     * the real vault's lock waits behind the prompt on its mutex, locked the vault right after the fingerprint, and the
     * lock screen asked a second time.
     */
    @Test
    fun `an unlock that starts while a lock is still closing sessions stays unlocked`() = runTest {
        val disposing = CompletableDeferred<Unit>()
        val slowSessions = object : ClusterSessions by sessions {
            override suspend fun disposeAll() {
                disposing.await()
                sessions.disposeAll()
            }
        }
        var prompts = 0
        val counting = object : CredentialVault by vault {
            override suspend fun unlock(): Outcome<Unit> {
                prompts++
                return vault.unlock()
            }
        }
        val lock = AppLock(
            UnlockApp(counting, slowSessions, FakeTokenRefreshes()),
            LockApp(slowSessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vault.state,
            writeWindow,
            time,
            backgroundScope,
            {},
        )
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)

        lock.lockNow()
        runCurrent()
        lock.unlockOnResume()
        runCurrent()
        disposing.complete(Unit)
        runCurrent()
        lock.unlockOnResume()
        runCurrent()

        assertEquals(LockState.Unlocked, lock.state.value)
        assertEquals(VaultState.Unlocked, vault.state.value)
        assertEquals(2, prompts, "one prompt to open the app, one after the lock")
    }

    /**
     * A prompt that is still open when the app locks again (it came up as the screen turned off) must close: it held
     * the vault, the next prompt failed behind it, and the lock screen asked a second time.
     */
    @Test
    fun `a lock cancels a prompt that is still open`() = runTest {
        var promptOpen = false
        var cancelled = false
        val waiting = object : CredentialVault by vault {
            override suspend fun unlock(): Outcome<Unit> {
                promptOpen = true
                try {
                    awaitCancellation()
                } finally {
                    promptOpen = false
                    cancelled = true
                }
            }
        }
        val lock = AppLock(
            UnlockApp(waiting, sessions, FakeTokenRefreshes()),
            LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vault.state,
            writeWindow,
            time,
            backgroundScope,
            {},
        )
        lock.unlock()
        runCurrent()
        assertTrue(promptOpen)

        lock.lockNow()
        runCurrent()

        assertTrue(cancelled, "the open prompt was not closed")
        assertEquals(LockState.Locked(), lock.state.value)
    }

    /** No prompt while the screen is off or behind the device's lock screen; it comes on the next return instead. */
    @Test
    fun `the lock screen does not prompt while the screen is off`() = runTest {
        var prompts = 0
        val counting = object : CredentialVault by vault {
            override suspend fun unlock(): Outcome<Unit> {
                prompts++
                return vault.unlock()
            }
        }
        var interactive = false
        val lock = AppLock(
            UnlockApp(counting, sessions, FakeTokenRefreshes()),
            LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vault.state,
            writeWindow,
            time,
            backgroundScope,
            onLock = {},
            canPrompt = { interactive },
        )
        lock.unlockOnResume()
        runCurrent()
        assertEquals(0, prompts)
        assertEquals(LockState.Locked(), lock.state.value)

        interactive = true
        lock.unlockOnResume()
        runCurrent()
        assertEquals(1, prompts)
        assertEquals(LockState.Unlocked, lock.state.value)
    }

    /** A lock while the app was away is enough: coming back after the timeout must not lock a second time. */
    @Test
    fun `coming back after a lock in the background does not lock again`() = runTest {
        var locks = 0
        val lock = AppLock(
            UnlockApp(vault, sessions, FakeTokenRefreshes()),
            LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vault.state,
            writeWindow,
            time,
            backgroundScope,
            onLock = { locks++ },
        )
        lock.unlock()
        runCurrent()
        lock.onBackground()
        lock.lockNow()
        runCurrent()
        time.advanceBy(2.minutes)
        lock.onForeground()
        runCurrent()
        assertEquals(1, locks)
    }

    @Test
    fun `the lock screen prompts by itself once per lock`() = runTest {
        var attempts = 0
        val counting = object : CredentialVault by vault {
            override suspend fun unlock(): Outcome<Unit> {
                attempts++
                return vault.unlock()
            }
        }
        val lock = AppLock(
            UnlockApp(counting, sessions, FakeTokenRefreshes()),
            LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vault.state,
            writeWindow,
            time,
            backgroundScope,
            {},
        )
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        lock.unlockOnResume()
        runCurrent()
        assertEquals(LockState.Locked(KubeFailure.AuthenticationCancelled), lock.state.value)
        lock.unlockOnResume()
        runCurrent()
        assertEquals(1, attempts, "a cancelled prompt is not shown again by itself")

        lock.lockNow()
        vault.unlockResult = Outcome.Success(Unit)
        lock.unlockOnResume()
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)
    }

    @Test
    fun `a vault that locks by itself locks the app`() = runTest {
        val lock = unlocked()
        vault.lock()
        runCurrent()
        assertEquals(LockState.Locked(), lock.state.value)
    }

    /** A lock whose cleanup fails half way still clears the clipboard and revokes the proofs. */
    @Test
    fun `onLock runs even when closing the sessions fails`() = runTest {
        val failures = mutableListOf<Throwable>()
        val scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob() + CoroutineExceptionHandler { _, e -> failures += e })
        var cleaned = 0
        val lock = AppLock(
            unlockApp = UnlockApp(vault, sessions, FakeTokenRefreshes()),
            lockApp = LockApp(
                sessions,
                FakeConnectionPool { throw IllegalStateException("engine close failed") },
                vault,
                idlePortForwards(),
                writeWindow,
                FakeTokenRefreshes(),
            ),
            vaultState = vault.state,
            writeWindow = writeWindow,
            timeSource = time,
            scope = scope,
            onLock = { cleaned++ },
        )
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)
        lock.lockNow()
        runCurrent()
        assertEquals(1, cleaned)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(listOf("engine close failed"), failures.map { it.message })
    }

    /** The app's scope ending during a lock (the process going away) still clears the clipboard and revokes the proofs. */
    @Test
    fun `onLock runs even when the lock is cancelled half way`() = runTest {
        val scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob())
        val hanging = object : ClusterSessions by sessions {
            override suspend fun disposeAll() = awaitCancellation()
        }
        var cleaned = 0
        val lock = AppLock(
            unlockApp = UnlockApp(vault, sessions, FakeTokenRefreshes()),
            lockApp = LockApp(hanging, FakeConnectionPool(), vault, idlePortForwards(), writeWindow, FakeTokenRefreshes()),
            vaultState = vault.state,
            writeWindow = writeWindow,
            timeSource = time,
            scope = scope,
            onLock = {
                yield()
                cleaned++
            },
        )
        lock.lockNow()
        runCurrent()
        scope.cancel()
        runCurrent()
        assertEquals(1, cleaned)
    }

    /**
     * A lock with the screen on: the lock screen is there at once and no refresh starts from then on; the vault waits
     * behind it for the refresh already sent, and an unlock asked for meanwhile prompts only once the vault has locked.
     */
    @Test
    fun `the lock screen comes at once while the vault waits for a refresh in flight`() = runTest {
        val order = mutableListOf<String>()
        val recording = object : CredentialVault by vault {
            override suspend fun lock() {
                order += "vault locked at $currentTime ms"
                vault.lock()
            }

            override suspend fun unlock(): Outcome<Unit> {
                order += "prompt at $currentTime ms"
                return vault.unlock()
            }
        }
        val lock = appLock(recording).also {
            it.unlock()
            runCurrent()
        }
        order.clear()
        assertTrue(refreshes.send())

        lock.lockNow(waitForRefreshes = true)
        assertEquals(LockState.Locked(), lock.state.value, "before the next frame")
        assertFalse(refreshes.send(), "no refresh starts after the lock began")
        runCurrent()
        assertEquals(1, sessions.disposeAllCount)
        assertEquals(VaultState.Unlocked, vault.state.value)

        lock.unlock()
        advanceTimeBy(1.seconds)
        refreshes.land()
        runCurrent()
        assertEquals(listOf("vault locked at 1000 ms", "prompt at 1000 ms"), order)
        assertEquals(LockState.Unlocked, lock.state.value)
        assertTrue(refreshes.send(), "the unlock lets refreshes start again")
    }

    /** Background timeout: a hanging refresh keeps the vault open for the bound only. */
    @Test
    fun `the background lock waits for a hanging refresh no longer than the bound`() = runTest {
        val lock = unlocked()
        assertTrue(refreshes.send())
        lock.onBackground()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(LockState.Locked(), lock.state.value)
        assertFalse(refreshes.send())
        assertEquals(VaultState.Unlocked, vault.state.value)
        advanceTimeBy(LockApp.REFRESH_WAIT)
        runCurrent()
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(1, refreshes.abandoned)
        assertEquals(1, onLockCalls)
    }

    /**
     * Screen off and device lock: the device may suspend right away, and the wait's timer does not count deep sleep, so
     * the vault locks at once and does not keep its key in memory through the sleep.
     */
    @Test
    fun `a screen-off lock with a refresh in flight locks the vault at once`() = runTest {
        val lock = unlocked()
        assertTrue(refreshes.send())
        lock.lockNow()
        assertEquals(LockState.Locked(), lock.state.value)
        assertFalse(refreshes.send())
        runCurrent()
        assertEquals(0, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(1, refreshes.abandoned)
        assertEquals(1, onLockCalls)
    }

    /** The power button pressed while a background lock still waits for a refresh cuts the wait. */
    @Test
    fun `a screen off during a running wait locks the vault at once`() = runTest {
        val lock = unlocked()
        assertTrue(refreshes.send())
        lock.onBackground()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(LockState.Locked(), lock.state.value)
        advanceTimeBy(1.seconds)
        assertEquals(VaultState.Unlocked, vault.state.value, "the background lock waits")

        lock.lockNow()
        runCurrent()
        assertEquals(61_000, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(1, refreshes.abandoned)
    }

    /** The sweep of the vault (`ClusterStore.removeLeftBehind`): not after a cancelled prompt, and it ends with the next lock. */
    @Test
    fun `what follows an unlock runs once the app shows, and a lock ends it`() = runTest {
        val states = mutableListOf<LockState>()
        var ended = 0
        lateinit var lock: AppLock
        lock = appLock(
            afterUnlock = {
                states += lock.state.value
                try {
                    awaitCancellation()
                } finally {
                    ended++
                }
            },
        )
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        lock.unlock()
        runCurrent()
        assertEquals(0, states.size)

        vault.unlockResult = Outcome.Success(Unit)
        repeat(2) { before ->
            lock.unlock()
            runCurrent()
            assertEquals(List<LockState>(before + 1) { LockState.Unlocked }, states)
            assertEquals(before, ended)
            lock.lockNow()
            runCurrent()
            assertEquals(before + 1, ended)
        }
    }
}
