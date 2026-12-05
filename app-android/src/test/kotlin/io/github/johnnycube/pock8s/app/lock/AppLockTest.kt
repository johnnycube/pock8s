package io.github.johnnycube.pock8s.app.lock

import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class AppLockTest {
    private val time = TestTime()
    private val vault = FakeCredentialVault(unlocked = false)
    private val sessions = FakeClusterSessions()
    private val writeWindow = WriteWindow(time)
    private var onLockCalls = 0

    private fun TestScope.appLock() = AppLock(
        unlockApp = UnlockApp(vault),
        lockApp = LockApp(sessions, vault),
        vaultState = vault.state,
        writeWindow = writeWindow,
        timeSource = time,
        scope = backgroundScope,
        onLock = { onLockCalls++ },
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

    @Test
    fun `locking closes write windows, sessions, the vault, clipboard and proofs`() = runTest {
        val lock = unlocked()
        val verifier = FakeReauthProofVerifier()
        val prod = ClusterId("prod")
        OpenWriteWindow(writeWindow, verifier)(prod, verifier.issue(ReauthPurpose.OpenWriteWindow(prod)))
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
    fun `an unlock that finishes after a lock does not unlock the app`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slowVault = object : CredentialVault by vault {
            override suspend fun unlock(): Outcome<Unit> {
                gate.await()
                return vault.unlock()
            }
        }
        val lock = AppLock(UnlockApp(slowVault), LockApp(sessions, vault), vault.state, writeWindow, time, backgroundScope, {})
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Unlocking, lock.state.value)
        lock.lockNow()
        gate.complete(Unit)
        runCurrent()
        assertEquals(LockState.Locked(), lock.state.value)
        assertEquals(VaultState.Locked, vault.state.value)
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
        val lock = AppLock(UnlockApp(counting), LockApp(sessions, vault), vault.state, writeWindow, time, backgroundScope, {})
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
}
