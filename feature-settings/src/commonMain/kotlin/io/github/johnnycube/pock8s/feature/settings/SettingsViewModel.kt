package io.github.johnnycube.pock8s.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WebLink
import io.github.johnnycube.pock8s.domain.usecase.settings.LockTimeoutDecision
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.seconds

/**
 * The app's settings. The values live in the store, which the lock, the theme and the rows read too, so the screen keeps no
 * copy: a rotation or a new process shows what was stored. Only the open prompt and its notice are the screen's own,
 * and a new process has no prompt open.
 *
 * A theme and a row size are saved at once. A shorter lock timeout too; a longer one goes through `ChangeLockTimeout`'s two steps with
 * the fingerprint or screen lock in between, and stays as it was when the prompt is cancelled or the proof is refused.
 */
class SettingsViewModel(
    private val useCases: SettingsUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope,
) : ViewModel(scope) {
    private data class Local(
        val busy: Boolean = false,
        val notice: SettingsNotice? = null,
        val appearanceNotice: SettingsNotice? = null,
        val exporting: Boolean = false,
        val exportNotice: ExportNotice? = null,
        val linkNotOpened: WebLink? = null,
    )

    private val local = MutableStateFlow(Local())
    private val settings = useCases.observeAppSettings()

    /** When the last link was handed to the browser. */
    private var linkOpened: ComparableTimeMark? = null

    init {
        // The ViewModel outlives the screen; what a tap on a link found does not, however the screen was left.
        viewModelScope.launch { navigator.stack.collect { if (it.top != Route.Settings) linkNotOpened(null) } }
    }

    val state: StateFlow<SettingsState> = combine(
        settings,
        local,
        useCases.observeActionLogSize().onStart {
            emit(0)
        },
        useCases.observeClusters().map { all -> all.any { it.id.isDemo } }.onStart { emit(false) }.distinctUntilChanged(),
    ) { settings, local, size, demo ->
        SettingsState(
            settings.theme,
            settings.lockTimeout,
            local.busy,
            local.notice,
            local.appearanceNotice,
            size,
            local.exporting,
            local.exportNotice,
            settings.rowSize,
            local.linkNotOpened,
            demo,
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialState())

    private fun initialState(): SettingsState = settings.value.let {
        SettingsState(theme = it.theme, lockTimeout = it.lockTimeout, rowSize = it.rowSize)
    }

    fun onIntent(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.SetTheme -> changeAppearance { useCases.changeTheme(intent.theme) }
            is SettingsIntent.SetRowSize -> changeAppearance { useCases.changeRowSize(intent.size) }
            is SettingsIntent.SetLockTimeout -> changeLockTimeout(intent.timeout)
            SettingsIntent.DismissNotice -> local.update {
                it.copy(notice = null, appearanceNotice = null, exportNotice = null, linkNotOpened = null)
            }
            SettingsIntent.OpenLicences -> navigator.drill(Route.Licences)
            is SettingsIntent.OpenLink -> openLink(intent.link)
            SettingsIntent.OpenDescriptors -> navigator.drill(Route.Descriptors)
            SettingsIntent.ExportActionLog -> export()
            SettingsIntent.Back -> if (!navigator.back()) navigator.navigate(Route.Home)
        }
    }

    /**
     * The screen still takes touches until the browser is in front, so the second tap of a double tap would open the
     * address again. After [ONE_TAP] a tap is meant, also in split screen, where pock8s never leaves the front. A tap that
     * opened nothing holds no other back.
     */
    private fun openLink(link: WebLink) {
        if (linkOpened?.let { it.elapsedNow() < ONE_TAP } == true) return
        val opened = useCases.openWebLink(link)
        linkOpened = if (opened == true) useCases.timeSource.markNow() else null
        linkNotOpened(link.takeIf { opened == false })
    }

    private fun linkNotOpened(link: WebLink?) = local.update { it.copy(linkNotOpened = link) }

    /**
     * The CSV is made in memory once the save dialog has given a place and the app is unlocked; nothing is written inside
     * the app's storage.
     */
    private fun export() {
        if (local.value.exporting) return
        local.update { it.copy(exporting = true, exportNotice = null) }
        viewModelScope.launch {
            val result = try {
                val day = useCases.clock.now().toString().take(DATE_LENGTH)
                useCases.actionLogFiles.save("pock8s-actions-$day.csv") { useCases.exportActionLog() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                SaveResult.FAILED
            }
            val notice = when (result) {
                SaveResult.SAVED -> ExportNotice.SAVED
                SaveResult.CANCELLED -> null
                SaveResult.FAILED -> ExportNotice.FAILED
            }
            local.update { it.copy(exporting = false, exportNotice = notice) }
        }
    }

    private fun changeAppearance(change: suspend () -> Outcome<Unit>) {
        viewModelScope.launch {
            val outcome = change()
            local.update {
                it.copy(appearanceNotice = (outcome as? Outcome.Failure)?.let { failed -> SettingsNotice.Failed(failed.failure) })
            }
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

        /** `2026-12-08` from an ISO instant. */
        const val DATE_LENGTH = 10

        val ONE_TAP = 1.seconds
    }
}
