package io.github.johnnycube.pock8s.feature.settings

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** The settings screen at compact, medium and expanded width in light and dark, and with large text. */
class SettingsScreenshotTest {
    @Test
    fun defaults() = ScreenshotMatrix.capture("settings") { SampleSettings() }

    @Test
    fun chosen() = ScreenshotMatrix.capture("settings-chosen", sizes = listOf(ScreenshotSize.COMPACT)) {
        SampleSettings(SettingsState(theme = ThemeChoice.TRUE_BLACK, lockTimeout = LockTimeout.IMMEDIATELY))
    }

    /** A longer time is waiting for the fingerprint or screen lock: the lock choices take no taps. */
    @Test
    fun waitingForConfirmation() = ScreenshotMatrix.capture(
        "settings-confirming",
        sizes = listOf(ScreenshotSize.COMPACT),
        height = LOCK_SHOWN,
    ) {
        SampleSettings(SettingsState(busy = true))
    }

    @Test
    fun cancelled() = ScreenshotMatrix.capture(
        "settings-cancelled",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
        height = LOCK_SHOWN,
    ) {
        SampleSettings(SettingsState(notice = SettingsNotice.Cancelled))
    }

    @Test
    fun failed() = ScreenshotMatrix.capture(
        "settings-failed",
        sizes = listOf(ScreenshotSize.COMPACT),
        height = LOCK_SHOWN,
    ) {
        SampleSettings(SettingsState(notice = SettingsNotice.Failed(KubeFailure.VaultKeyInvalidated)))
    }

    /** The action log with entries, after an export was saved. */
    @Test
    fun actionLogSaved() = ScreenshotMatrix.capture(
        "settings-action-log",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
    ) {
        SampleSettings(SettingsState(actionLogSize = 42, exportNotice = ExportNotice.SAVED))
    }

    /** Font scale 2 at 320 dp: everything wraps, nothing is cut. */
    @Test
    fun largeFont() = ScreenshotMatrix.captureLargeFont("settings", height = 3400) { SampleSettings(SettingsState(actionLogSize = 42)) }

    private companion object {
        /** High enough for the whole section of the app lock with its notice, below the appearance. */
        const val LOCK_SHOWN = 1100
    }
}
