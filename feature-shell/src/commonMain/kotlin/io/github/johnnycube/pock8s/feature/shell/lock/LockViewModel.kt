package io.github.johnnycube.pock8s.feature.shell.lock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Drives [LockScreen]. Whether the app is locked is the vault's state, observed by the composition root; this only
 * runs [UnlockApp] and turns its failure into the message the user can act on. A second tap while the system prompt is
 * up is ignored, so two prompts never stack.
 */
class LockViewModel(
    private val unlockApp: UnlockApp,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val mutableState = MutableStateFlow(LockState())
    val state: StateFlow<LockState> = mutableState.asStateFlow()

    fun onIntent(intent: LockIntent) {
        when (intent) {
            LockIntent.Unlock -> unlock()
        }
    }

    private fun unlock() {
        if (mutableState.value.unlocking) return
        mutableState.value = LockState(unlocking = true)
        viewModelScope.launch {
            val failure = when (val outcome = unlockApp()) {
                is Outcome.Success -> null
                is Outcome.Failure -> when (outcome.failure) {
                    KubeFailure.AuthenticationCancelled -> LockFailure.CANCELLED
                    KubeFailure.VaultKeyInvalidated -> LockFailure.KEY_INVALIDATED
                    else -> LockFailure.FAILED
                }
            }
            mutableState.value = LockState(unlocking = false, failure = failure)
        }
    }
}
