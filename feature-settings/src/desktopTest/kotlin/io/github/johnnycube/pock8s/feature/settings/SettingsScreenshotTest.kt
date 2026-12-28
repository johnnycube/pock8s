package io.github.johnnycube.pock8s.feature.settings

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.model.WebLink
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

    @Test
    fun actionLogWithTheDemo() = ScreenshotMatrix.capture("settings-action-log-demo", sizes = listOf(ScreenshotSize.EXPANDED)) {
        SampleSettings(SettingsState(demo = true))
    }

    /** Font scale 2 at 320 dp: everything wraps, nothing is cut. */
    @Test
    fun largeFont() = ScreenshotMatrix.captureLargeFont("settings", height = 3400) { SampleSettings(SettingsState(actionLogSize = 42)) }

    /** The end of the page: the licences and the privacy policy. */
    @Test
    fun about() = ScreenshotMatrix.capture(
        "settings-about",
        interact = { onNodeWithTag(SettingsTags.PRIVACY).performScrollTo() },
    ) { SampleSettings() }

    /** Font scale 2 at 320 dp, high enough for the whole page: the address wraps, nothing is cut. */
    @Test
    fun aboutLargeFont() = ScreenshotMatrix.captureLargeFont("settings-about", height = 5000) { SampleSettings() }

    @Test
    fun linkNotOpened() = ScreenshotMatrix.capture("settings-link-not-opened", sizes = listOf(ScreenshotSize.COMPACT)) {
        SampleSettings(SettingsState(linkNotOpened = WebLink.PRIVACY))
    }

    private companion object {
        /** High enough for the whole section of the app lock with its notice, below the appearance. */
        const val LOCK_SHOWN = 1100
    }
}
