package io.github.johnnycube.pock8s.domain.usecase.lock

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnlockAppTest {
    @Test
    fun unlocksTheVaultOrReportsWhy() = runTest {
        val vault = FakeCredentialVault(unlocked = false)
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        assertEquals(Outcome.Failure(KubeFailure.AuthenticationCancelled), UnlockApp(vault)())
        assertEquals(VaultState.Locked, vault.state.value)
        vault.unlockResult = Outcome.Success(Unit)
        assertEquals(Outcome.Success(Unit), UnlockApp(vault)())
        assertEquals(VaultState.Unlocked, vault.state.value)
    }
}

class LockAppTest {
    @Test
    fun closesEverySessionBeforeLockingTheVault() = runTest {
        val sessions = FakeClusterSessions()
        val vault = FakeCredentialVault()
        sessions.open(ClusterId("a"))
        val session = sessions.session(ClusterId("a"))
        LockApp(sessions, vault)()
        assertEquals(1, sessions.disposeAllCount)
        assertTrue(session.closed)
        assertTrue(sessions.live.value.isEmpty())
        assertEquals(VaultState.Locked, vault.state.value)
    }
}
