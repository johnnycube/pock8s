package io.github.johnnycube.pock8s.feature.shell

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The app lock runs `UnlockApp`; the lock screen turns its failure into the message the user can act on. */
class LockFailureTest {
    @Test
    fun `each failure has its own message`() {
        val cases = mapOf(
            KubeFailure.AuthenticationCancelled to LockFailure.CANCELLED,
            KubeFailure.NoScreenLock to LockFailure.NO_SCREEN_LOCK,
            KubeFailure.TooManyTries to LockFailure.TOO_MANY_TRIES,
            KubeFailure.PromptClosed to LockFailure.PROMPT_CLOSED,
            KubeFailure.VaultFileUnavailable to LockFailure.FILE_UNAVAILABLE,
            KubeFailure.VaultKeyInvalidated to LockFailure.KEY_INVALIDATED,
            KubeFailure.VaultDamaged to LockFailure.DAMAGED,
            KubeFailure.ResetIncomplete to LockFailure.RESET_INCOMPLETE,
            KubeFailure.KeystoreUnavailable to LockFailure.KEYSTORE_SILENT,
            KubeFailure.SoftwareKeysOnly to LockFailure.SOFTWARE_KEYS,
            KubeFailure.Unexpected("hardware") to LockFailure.FAILED,
            KubeFailure.VaultLocked to LockFailure.FAILED,
        )
        cases.forEach { (failure, expected) -> assertEquals(expected, LockFailure.of(failure), "$failure") }
    }

    /**
     * Wrong fingers until Android locks the prompt out, or a prompt left to time out, used to arrive as `Unexpected`, so as
     * FAILED, and offered Reset vault to whoever held the phone. They prove nothing about the vault.
     */
    @Test
    fun `a lockout and a closed prompt and no screen lock offer no reset`() {
        listOf(KubeFailure.TooManyTries, KubeFailure.PromptClosed, KubeFailure.NoScreenLock, KubeFailure.AuthenticationCancelled)
            .forEach { assertFalse(LockFailure.of(it).offersReset, "$it") }
    }

    /**
     * A damaged vault used to read as FAILED, whose screen had no reset: the user stayed locked out. A file that gave
     * no answer offers it only after a few tries in a row, and what anyone can bring about never does.
     */
    @Test
    fun `the reset is offered only where the vault may be lost or a reset is the way on`() {
        val offering = LockFailure.entries.filter { it.offersReset }.toSet()
        assertEquals(
            setOf(
                LockFailure.FILE_STILL_UNAVAILABLE,
                LockFailure.KEYSTORE_STILL_SILENT,
                LockFailure.KEY_INVALIDATED,
                LockFailure.DAMAGED,
                LockFailure.RESET_INCOMPLETE,
                LockFailure.FAILED,
            ),
            offering,
        )
    }

    /** Another try is offered for every failure but the one that no try can get over, and that one never offers a reset. */
    @Test
    fun `only software keys offer neither unlock nor reset however often they fail`() {
        assertEquals(listOf(LockFailure.SOFTWARE_KEYS), LockFailure.entries.filterNot { it.offersUnlock })
        assertEquals(LockFailure.SOFTWARE_KEYS, LockFailure.of(KubeFailure.SoftwareKeysOnly, inARow = 100, deviceLocks = 100))
    }

    /** A file broken for good (a storage fault) must not be a dead end that only clearing the app's data ends. */
    @Test
    fun `a vault file that keeps giving no answer is offered the reset after a few tries`() {
        val tries = LockFailure.FILE_TRIES_BEFORE_RESET
        assertEquals(LockFailure.FILE_UNAVAILABLE, LockFailure.of(KubeFailure.VaultFileUnavailable, inARow = tries - 1))
        assertEquals(LockFailure.FILE_STILL_UNAVAILABLE, LockFailure.of(KubeFailure.VaultFileUnavailable, inARow = tries))
        assertEquals(LockFailure.DAMAGED, LockFailure.of(KubeFailure.VaultDamaged, inARow = tries))
    }

    /**
     * Android 12 to 14 refuses an intact key after a weak face unlock until the phone is locked and unlocked in a
     * strong way. A reset offered before that made people delete good credentials.
     */
    @Test
    fun `a Keystore that does not give the key is offered the reset only across two locks of the phone`() {
        val failure = KubeFailure.KeystoreUnavailable
        val locks = LockFailure.DEVICE_LOCKS_BEFORE_RESET
        assertEquals(LockFailure.KEYSTORE_SILENT, LockFailure.of(failure, inARow = 100))
        assertEquals(LockFailure.KEYSTORE_SILENT, LockFailure.of(failure, inARow = 100, deviceLocks = locks - 1))
        assertEquals(LockFailure.KEYSTORE_STILL_SILENT, LockFailure.of(failure, inARow = locks + 1, deviceLocks = locks))
    }
}
