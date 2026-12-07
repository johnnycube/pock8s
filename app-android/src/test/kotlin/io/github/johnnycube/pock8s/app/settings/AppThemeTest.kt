package io.github.johnnycube.pock8s.app.settings

import android.Manifest
import android.app.Application
import android.app.UiModeManager
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.MainActivity
import io.github.johnnycube.pock8s.app.Pock8sApplication
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.feature.shell.lock.LockTags
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Review L2: the theme as the app wires it, not a test's own wrapper. The real activity, graph and settings store; the
 * lock screen is the first frame, and a changed theme reaches it and the window at once, without a restart.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class AppThemeTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val graph get() = (compose.activity.application as Pock8sApplication).graph

    private val uiMode get() = compose.activity.getSystemService(UiModeManager::class.java)

    private fun windowCanvas(): Int = (compose.activity.window.decorView.background as ColorDrawable).color

    @After
    fun resetTheme() = runBlocking {
        graph.settingsUseCases.changeTheme(ThemeChoice.SYSTEM)
        Unit
    }

    /** Review L6: Android draws the splash of the next start before the app runs; it follows the app's night mode. */
    @Test
    fun `the system is told the app's night mode for its splash screen`() {
        for ((choice, mode) in listOf(
            ThemeChoice.LIGHT to UiModeManager.MODE_NIGHT_NO,
            ThemeChoice.TRUE_BLACK to UiModeManager.MODE_NIGHT_YES,
            ThemeChoice.SYSTEM to UiModeManager.MODE_NIGHT_AUTO,
        )) {
            runBlocking { graph.settingsUseCases.changeTheme(choice) }
            compose.waitForIdle()
            assertEquals(mode, shadowOf(uiMode).applicationNightMode, choice.name)
        }
    }

    @Test
    fun `the lock screen starts in the system theme and follows a changed theme at once`() {
        compose.onNodeWithTag(LockTags.SCREEN).assertExists()
        // Robolectric's configuration is not night: System means light.
        assertEquals(Pock8sColors.Light.canvas.toArgb(), windowCanvas())

        for ((choice, colors) in listOf(ThemeChoice.TRUE_BLACK to Pock8sColors.TrueBlack, ThemeChoice.DARK to Pock8sColors.Dark)) {
            runBlocking { graph.settingsUseCases.changeTheme(choice) }
            compose.waitForIdle()
            compose.onNodeWithTag(LockTags.SCREEN).assertExists()
            assertEquals(colors.canvas.toArgb(), windowCanvas(), "window background in ${choice.name}")
            assertEquals(UiModeManager.MODE_NIGHT_YES, shadowOf(uiMode).applicationNightMode, "the system's splash in ${choice.name}")
        }
    }
}
