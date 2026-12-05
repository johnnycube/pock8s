package io.github.johnnycube.pock8s.feature.shell

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import kotlin.test.Test
import kotlin.test.assertEquals

/** The app lock runs `UnlockApp`; the lock screen turns its failure into the message the user can act on. */
class LockFailureTest {
    @Test
    fun `each failure has its own message`() {
        val cases = mapOf(
            KubeFailure.AuthenticationCancelled to LockFailure.CANCELLED,
            KubeFailure.VaultKeyInvalidated to LockFailure.KEY_INVALIDATED,
            KubeFailure.Unexpected("hardware") to LockFailure.FAILED,
            KubeFailure.VaultLocked to LockFailure.FAILED,
        )
        cases.forEach { (failure, expected) -> assertEquals(expected, LockFailure.of(failure), "$failure") }
    }
}
