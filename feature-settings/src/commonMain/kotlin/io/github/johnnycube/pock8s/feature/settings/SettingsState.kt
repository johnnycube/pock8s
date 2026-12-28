package io.github.johnnycube.pock8s.feature.settings

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.model.WebLink

/** The app's settings screen: theme, size of rows and keys, and lock timeout, each one choice out of a fixed list. */
data class SettingsState(
    val theme: ThemeChoice = ThemeChoice.DEFAULT,
    val lockTimeout: LockTimeout = LockTimeout.DEFAULT,
    /** A re-authentication prompt is open: the lock choices take no taps until it ends. */
    val busy: Boolean = false,
    /** Why the last lock timeout was not saved, shown in the lock section. */
    val notice: SettingsNotice? = null,
    /** Why the last theme or row size was not saved, shown in the appearance section. */
    val appearanceNotice: SettingsNotice? = null,
    /** Actions in the local action log. */
    val actionLogSize: Long = 0,
    /** The export is being written or the save dialog is open. */
    val exporting: Boolean = false,
    val exportNotice: ExportNotice? = null,
    val rowSize: RowSize = RowSize.DEFAULT,
    /** The link whose last tap opened nothing, for want of a browser or because Android refused the start. */
    val linkNotOpened: WebLink? = null,
    /** The demo cluster is there: its actions are not in the log, and the log says so. */
    val demo: Boolean = false,
) {
    val themes: List<ThemeChoice> get() = ThemeChoice.entries
    val rowSizes: List<RowSize> get() = RowSize.entries
    val lockTimeouts: List<LockTimeout> get() = LockTimeout.entries
}

/** Why a choice was not saved. A saved choice needs no notice: the selection moves. */
sealed interface SettingsNotice {
    data object Cancelled : SettingsNotice

    /** The proof did not count (stale, used or for another change). */
    data object Refused : SettingsNotice

    /** The prompt failed, or the setting could not be stored. */
    data class Failed(val failure: KubeFailure) : SettingsNotice
}

/** How the last export of the action log ended; a cancelled save dialog needs no word. */
enum class ExportNotice { SAVED, FAILED }

sealed interface SettingsIntent {
    data class SetTheme(val theme: ThemeChoice) : SettingsIntent

    data class SetRowSize(val size: RowSize) : SettingsIntent

    data class SetLockTimeout(val timeout: LockTimeout) : SettingsIntent

    data object DismissNotice : SettingsIntent

    data object OpenLicences : SettingsIntent

    /** Opens the address in the browser; one of the fixed ones, so no intent can carry another. */
    data class OpenLink(val link: WebLink) : SettingsIntent

    /** Settings › Descriptors: the user's imported descriptor files. */
    data object OpenDescriptors : SettingsIntent

    /** Saves the action log as a CSV file where the user chooses. */
    data object ExportActionLog : SettingsIntent

    data object Back : SettingsIntent
}
