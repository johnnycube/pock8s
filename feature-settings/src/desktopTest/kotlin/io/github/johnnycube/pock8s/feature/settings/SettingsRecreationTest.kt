package io.github.johnnycube.pock8s.feature.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

/** Rotation or split screen keeps where the user had scrolled to. The choices themselves live in the store. */
@OptIn(ExperimentalTestApi::class)
class SettingsRecreationTest {
    private val compactLight = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)

    @Test
    fun theScrollPositionSurvivesRecreation() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        // A short window, a phone in landscape, so the lock choices sit below the fold.
        height = 420,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val restoration = RecreationTester(this)
        restoration.setContent { Themed(compactLight) { SettingsScreen(SettingsState(), onIntent = {}) } }
        onNodeWithTag(SettingsTags.theme(ThemeChoice.SYSTEM)).assertIsDisplayed()
        onNodeWithTag(SettingsTags.lockTimeout(LockTimeout.MINUTES_5)).performScrollTo().assertIsDisplayed()
        onNodeWithTag(SettingsTags.theme(ThemeChoice.SYSTEM)).assertIsNotDisplayed()

        restoration.recreate()

        onNodeWithTag(SettingsTags.lockTimeout(LockTimeout.MINUTES_5)).assertIsDisplayed()
        onNodeWithTag(SettingsTags.theme(ThemeChoice.SYSTEM)).assertIsNotDisplayed()
    }

    /**
     * Regression: pock8s locked while Android's save dialog was open, Settings opened at its top, and "The action log is
     * saved." was out of sight. Shown once, it does not pull a page back that the user scrolled away.
     */
    @Test
    fun whatAnExportSaysIsInViewWhenThePageOpens() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = 420,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val restoration = RecreationTester(this)
        val state = SettingsState(exportNotice = ExportNotice.SAVED)
        restoration.setContent { Themed(compactLight) { SettingsScreen(state, onIntent = {}) } }
        waitForIdle()
        onNodeWithTag(SettingsTags.NOTICE).assertIsDisplayed()

        onNodeWithTag(SettingsTags.theme(ThemeChoice.SYSTEM)).performScrollTo()
        restoration.recreate()
        waitForIdle()
        onNodeWithTag(SettingsTags.theme(ThemeChoice.SYSTEM)).assertIsDisplayed()
    }
}
