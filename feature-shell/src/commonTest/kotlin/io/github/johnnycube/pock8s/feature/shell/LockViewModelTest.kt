package io.github.johnnycube.pock8s.feature.shell

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockIntent
import io.github.johnnycube.pock8s.feature.shell.lock.LockState
import io.github.johnnycube.pock8s.feature.shell.lock.LockViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class LockViewModelTest {
    @Test
    fun `a successful unlock opens the vault and leaves no message`() = runTest(UnconfinedTestDispatcher()) {
        val vault = FakeCredentialVault(unlocked = false)
        val viewModel = LockViewModel(UnlockApp(vault), backgroundScope)
        viewModel.onIntent(LockIntent.Unlock)
        assertEquals(VaultState.Unlocked, vault.state.value)
        assertEquals(LockState(), viewModel.state.value)
    }

    @Test
    fun `each failure has its own message`() = runTest(UnconfinedTestDispatcher()) {
        val vault = FakeCredentialVault(unlocked = false)
        val viewModel = LockViewModel(UnlockApp(vault), backgroundScope)
        val cases = mapOf(
            KubeFailure.AuthenticationCancelled to LockFailure.CANCELLED,
            KubeFailure.VaultKeyInvalidated to LockFailure.KEY_INVALIDATED,
            KubeFailure.Unexpected("hardware") to LockFailure.FAILED,
        )
        cases.forEach { (failure, expected) ->
            vault.unlockResult = Outcome.Failure(failure)
            viewModel.onIntent(LockIntent.Unlock)
            assertEquals(LockState(failure = expected), viewModel.state.value)
        }
    }
}
