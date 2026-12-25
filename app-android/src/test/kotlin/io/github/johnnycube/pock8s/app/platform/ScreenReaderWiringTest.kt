package io.github.johnnycube.pock8s.app.platform

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.AndroidComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.children
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/** The app itself listens to a screen reader, on the lock screen too, and leaves it in place when something scrolls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class ScreenReaderWiringTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    init {
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).run {
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
    }

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun views(view: View): Sequence<View> =
        sequenceOf(view) + ((view as? ViewGroup)?.children?.flatMap(::views) ?: emptySequence())

    @Test
    fun theAppHearsWhereAScreenReaderIs() {
        compose.waitForIdle()
        val drawnInto = views(compose.activity.window.decorView).first { it.accessibilityNodeProvider != null }
        assertNotNull((drawnInto.parent as ViewGroup).accessibilityDelegate)
    }

    /** The application sets it as it starts, before any activity can compose. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun aScrollMovesNoScreenReader() {
        assertFalse(AndroidComposeUiFlags.isScrollAccessibilityFocusEventEnabled)
    }
}
