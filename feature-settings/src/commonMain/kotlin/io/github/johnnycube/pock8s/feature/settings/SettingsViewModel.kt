package io.github.johnnycube.pock8s.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.usecase.settings.LockTimeoutDecision
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The app's settings. Both values live in the store, which the lock and the theme read too, so the screen keeps no
 * copy: a rotation or a new process shows what was stored. Only the open prompt and its notice are the screen's own,
 * and a new process has no prompt open.
 *
 * A theme is saved at once. A shorter lock timeout too; a longer one goes through `ChangeLockTimeout`'s two steps with
 * the fingerprint or screen lock in between, and stays as it was when the prompt is cancelled or the proof is refused.
 */
class SettingsViewModel(
    private val useCases: SettingsUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope,
) : ViewModel(scope) {
    private data class Local(val busy: Boolean = false, val notice: SettingsNotice? = null, val themeNotice: SettingsNotice? = null)

    private val local = MutableStateFlow(Local())
    private val settings = useCases.observeAppSettings()

    val state: StateFlow<SettingsState> = combine(settings, local) { settings, local ->
        SettingsState(settings.theme, settings.lockTimeout, local.busy, local.notice, local.themeNotice)
    }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialState())

    private fun initialState(): SettingsState = settings.value.let { SettingsState(theme = it.theme, lockTimeout = it.lockTimeout) }

    fun onIntent(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.SetTheme -> changeTheme(intent.theme)
            is SettingsIntent.SetLockTimeout -> changeLockTimeout(intent.timeout)
            SettingsIntent.DismissNotice -> local.update { it.copy(notice = null, themeNotice = null) }
            SettingsIntent.OpenLicences -> navigator.drill(Route.Licences)
            SettingsIntent.Back -> if (!navigator.back()) navigator.navigate(Route.Home)
        }
    }

    private fun changeTheme(theme: ThemeChoice) {
        viewModelScope.launch {
            val outcome = useCases.changeTheme(theme)
            local.update { it.copy(themeNotice = (outcome as? Outcome.Failure)?.let { failed -> SettingsNotice.Failed(failed.failure) }) }
        }
    }

    private fun changeLockTimeout(timeout: LockTimeout) {
        if (local.value.busy || settings.value.lockTimeout == timeout) return
        local.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val notice = when (val first = useCases.changeLockTimeout(timeout)) {
                LockTimeoutDecision.Saved -> null
                LockTimeoutDecision.ProofRejected -> SettingsNotice.Refused
                is LockTimeoutDecision.Failed -> SettingsNotice.Failed(first.failure)
                is LockTimeoutDecision.RequiresReauth -> lengthen(timeout, first.purpose)
            }
            local.update { it.copy(busy = false, notice = notice) }
        }
    }

    /** Prompts for exactly this change and tries once more with the proof; null when saved. */
    private suspend fun lengthen(timeout: LockTimeout, purpose: ReauthPurpose.LengthenLockTimeout): SettingsNotice? =
        when (val prompt = useCases.reauthenticate(purpose)) {
            is Outcome.Failure -> when (prompt.failure) {
                KubeFailure.AuthenticationCancelled -> SettingsNotice.Cancelled
                else -> SettingsNotice.Failed(prompt.failure)
            }
            // Anything but Saved means the proof did not count; never loop on the prompt.
            is Outcome.Success -> when (val second = useCases.changeLockTimeout(timeout, prompt.value)) {
                LockTimeoutDecision.Saved -> null
                is LockTimeoutDecision.Failed -> SettingsNotice.Failed(second.failure)
                else -> SettingsNotice.Refused
            }
        }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
