package io.github.johnnycube.pock8s.app.lock

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.lock.ResetVault
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Reset vault on the lock screen runs in the app lock's scope, through `ResetVault`, and unlocks afterwards. */
class AppLockResetTest {
    private val time = TestTime()
    private val vault = FakeCredentialVault(unlocked = false)
    private val sessions = FakeClusterSessions()
    private val authority = TestWriteAuthority(time)
    private val refreshes = FakeTokenRefreshes()
    private var resets = 0
    private var deviceLocks = 0

    private val gatedVault = object : CredentialVault by vault {
        override suspend fun reset() {
            resets++
            vault.reset()
        }
    }

    private fun TestScope.appLock(gate: CompletableDeferred<Unit>? = null) = AppLock(
        unlockApp = UnlockApp(vault, sessions, refreshes),
        lockApp = LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), authority.window, refreshes),
        vaultState = vault.state,
        writeWindow = authority.window,
        timeSource = time,
        scope = backgroundScope,
        onLock = {},
        onDeviceLocked = { deviceLocks++ },
        resetVaultUseCase = {
            gate?.await()
            ResetVault(sessions, authority.window, gatedVault)()
        },
    )

    private fun TestScope.failedUnlock(lock: AppLock, failure: KubeFailure) {
        vault.unlockResult = Outcome.Failure(failure)
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Locked(failure), lock.state.value)
    }

    @Test
    fun `a reset after a damaged vault resets and then prompts once`() = runTest {
        val lock = appLock()
        failedUnlock(lock, KubeFailure.VaultDamaged)
        vault.unlockResult = Outcome.Success(Unit)

        lock.resetVault()
        assertEquals(LockState.Unlocking, lock.state.value)
        runCurrent()
        assertEquals(1, vault.resetCount)
        assertEquals(1, sessions.disposeAllCount)
        assertEquals(LockState.Unlocked, lock.state.value)
        assertEquals(VaultState.Unlocked, vault.state.value)
    }

    @Test
    fun `a reset that fails is shown and can be asked for again`() = runTest {
        val lock = appLock()
        failedUnlock(lock, KubeFailure.KeystoreUnavailable)
        vault.failingReset = true
        lock.resetVault()
        runCurrent()
        assertEquals(LockState.Locked(KubeFailure.ResetIncomplete), lock.state.value)
        // Its own words, not "Unlock failed": the user must know the reset did not happen or only half.
        assertEquals(LockFailure.RESET_INCOMPLETE, lockScreenState(lock.state.value, softwareKeys = false).failure)
        assertTrue(LockFailure.RESET_INCOMPLETE.offersReset)

        vault.failingReset = false
        vault.unlockResult = Outcome.Success(Unit)
        lock.resetVault()
        runCurrent()
        assertEquals(LockState.Unlocked, lock.state.value)
        assertEquals(1, vault.resetCount)
    }

    @Test
    fun `a second tap while a reset runs starts no second one, and unlock waits too`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val lock = appLock(gate)
        failedUnlock(lock, KubeFailure.VaultKeyInvalidated)
        lock.resetVault()
        runCurrent()
        lock.resetVault()
        lock.unlock()
        runCurrent()
        assertEquals(LockState.Unlocking, lock.state.value)
        vault.unlockResult = Outcome.Success(Unit)
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, resets)
        assertEquals(LockState.Unlocked, lock.state.value)
    }

    /** A lock that comes while the reset runs keeps its lock screen; the reset still finishes (`ResetVault`). */
    @Test
    fun `a lock during the reset keeps its own lock screen and the reset finishes`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val lock = appLock(gate)
        failedUnlock(lock, KubeFailure.VaultDamaged)
        lock.resetVault()
        runCurrent()
        lock.lockNow()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, vault.resetCount)
        assertEquals(LockState.Locked(), lock.state.value)
    }

    /**
     * A vault file that cannot be read on every try (a storage fault) offers the reset after a few in a row, so it is no
     * dead end. Another failure or a success in between starts the row over; a lock does not.
     */
    @Test
    fun `a vault file that keeps giving no answer is offered the reset after a few tries in a row`() = runTest {
        val lock = appLock()
        fun shown() = lockScreenState(lock.state.value, softwareKeys = false).failure
        vault.unlockResult = Outcome.Failure(KubeFailure.VaultFileUnavailable)
        repeat(LockFailure.FILE_TRIES_BEFORE_RESET - 1) {
            lock.unlock()
            runCurrent()
            assertEquals(LockFailure.FILE_UNAVAILABLE, shown())
        }
        failedUnlock(lock, KubeFailure.AuthenticationCancelled)
        vault.unlockResult = Outcome.Failure(KubeFailure.VaultFileUnavailable)
        repeat(LockFailure.FILE_TRIES_BEFORE_RESET - 1) {
            lock.unlock()
            runCurrent()
        }
        assertEquals(LockFailure.FILE_UNAVAILABLE, shown(), "a cancel started the row over")
        lock.lockNow()
        runCurrent()
        lock.unlock()
        runCurrent()
        assertEquals(LockFailure.FILE_STILL_UNAVAILABLE, shown())
        assertEquals(
            LockState.Locked(KubeFailure.VaultFileUnavailable, inARow = LockFailure.FILE_TRIES_BEFORE_RESET, deviceLocks = 1),
            lock.state.value,
        )
    }

    /** A release build on an emulator: a reset would delete the credentials and change nothing. */
    @Test
    fun `software keys only never offer the reset, however often they fail, and nothing is deleted`() = runTest {
        val lock = appLock()
        vault.entries[VaultRef("cluster/lab/token")] = VaultSecret.BearerToken(SecretValue("t"))
        vault.unlockResult = Outcome.Failure(KubeFailure.SoftwareKeysOnly)
        repeat(5) {
            lock.unlock()
            runCurrent()
            val shown = lockScreenState(lock.state.value, softwareKeys = false)
            assertEquals(LockFailure.SOFTWARE_KEYS, shown.failure)
            assertEquals(false, shown.failure?.offersReset)
            assertFalse(shown.offersUnlock)
            lock.lockNow()
            runCurrent()
        }
        assertEquals(0, resets)
        assertEquals(setOf(VaultRef("cluster/lab/token")), vault.entries.keys)
    }

    @Test
    fun `nothing is reset while the app is unlocked`() = runTest {
        vault.unlockResult = Outcome.Success(Unit)
        val lock = appLock()
        lock.unlock()
        runCurrent()
        lock.resetVault()
        runCurrent()
        assertEquals(0, resets)
        assertEquals(LockState.Unlocked, lock.state.value)
    }

    /**
     * Failures alone offer no reset for a Keystore that withholds the key, and one lock of the phone does not either:
     * who unlocks it by face does so again by habit, and taps Unlock as often as before.
     */
    @Test
    fun `a silent Keystore is offered the reset only after two locks of the phone in the row`() = runTest {
        val lock = appLock()
        vault.unlockResult = Outcome.Failure(KubeFailure.KeystoreUnavailable)
        fun shown(): LockFailure? {
            lock.unlock()
            runCurrent()
            return lockScreenState(lock.state.value, softwareKeys = false).failure
        }
        // A lock before the first failure says nothing about the ones after it.
        lock.lockNow(false)
        runCurrent()
        repeat(4) { assertEquals(LockFailure.KEYSTORE_SILENT, shown()) }
        lock.lockNow(false)
        runCurrent()
        assertEquals(2, deviceLocks)
        repeat(4) { assertEquals(LockFailure.KEYSTORE_SILENT, shown()) }
        // Two locks with no failure between them are one.
        repeat(2) { lock.lockNow(false) }
        runCurrent()
        assertEquals(LockFailure.KEYSTORE_STILL_SILENT, shown())
        assertEquals(LockFailure.KEYSTORE_STILL_SILENT, shown(), "a tap more takes nothing back")
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        shown()
        vault.unlockResult = Outcome.Failure(KubeFailure.KeystoreUnavailable)
        repeat(3) { assertEquals(LockFailure.KEYSTORE_SILENT, shown()) }
    }
}
