package io.github.johnnycube.pock8s.app.clipboard

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.MainActivity
import io.github.johnnycube.pock8s.app.Pock8sApplication
import io.github.johnnycube.pock8s.app.lock.LockState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * Device walk S1: a Secret's value copied, the app in the background over the 60-second mark, and back: the value was
 * still on the clipboard 102 seconds after the copy and after a lock and an unlock. A clear that waits must run when
 * the activity's window gets focus, first, locked or not; a composition saw the focus too late or not at all.
 *
 * Robolectric runs the app's timer whenever its clock moves, so the timer cannot be held back here as Android's freezer
 * holds it; `SensitiveClipboardTest` proves the clear at focus once the time ran out without the timer. This test proves
 * the wiring with the other clear only focus starts: a sensitive clip of an ended process, whose time ran out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class ClipboardFocusWiringTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val graph get() = (compose.activity.application as Pock8sApplication).graph
    private val system get() = compose.activity.getSystemService(ClipboardManager::class.java)

    private fun text(): CharSequence? = system.primaryClip?.getItemAt(0)?.text

    @Test
    fun theWindowsFocusClearsAClipWhoseTimeRanOutWhileTheAppIsLocked() {
        assertIs<LockState.Locked>(graph.appLock.state.value)
        // Copied by a process that ended before its timer ran.
        val ended = CoroutineScope(Job().apply { cancel() })
        SensitiveClipboard(AndroidClipboardPort(compose.activity.application), ended).copySecret("FAKE-test-value")
        ShadowSystemClock.advanceBy(102.seconds.toJavaDuration())
        assertEquals("FAKE-test-value", text())

        compose.activity.onWindowFocusChanged(true)

        assertFalse(system.hasPrimaryClip() && text() == "FAKE-test-value", "cleared at the focus")
    }

    @Test
    fun aFocusLeavesAnotherAppsClip() {
        system.setPrimaryClip(ClipData.newPlainText("notes", "shopping list"))
        ShadowSystemClock.advanceBy(102.seconds.toJavaDuration())
        compose.activity.onWindowFocusChanged(true)
        assertEquals("shopping list", text())
    }

    /**
     * Second device walk, S1: copy, power key. The activity hands the focus it loses to the clipboard, and with the device
     * no longer interactive the copy goes at once, not at the next focus.
     */
    @Test
    // Not `turnScreenOn`, which also sends the screen-off broadcast: its lock clears too and would hide a missing hook.
    @Suppress("DEPRECATION")
    fun theFocusLostAsTheScreenGoesOffClearsTheCopy() {
        compose.activity.onWindowFocusChanged(true)
        graph.clipboard.copySecret("FAKE-test-value")
        shadowOf(compose.activity.getSystemService(PowerManager::class.java)).setIsInteractive(false)

        compose.activity.onWindowFocusChanged(false)

        assertFalse(system.hasPrimaryClip() && text() == "FAKE-test-value", "cleared as the screen went off")
    }

    /**
     * The activity ends (the user backs out of it) and no focus loss reaches the clipboard. The process's stop, which
     * androidx reports 700 ms after the last activity stopped, still ends the claim: the application registers it, as
     * poctos's does, since an observer of a composition is disposed with the activity, before then.
     *
     * Robolectric does not drive `ProcessLifecycleOwner` (it stays INITIALIZED), so the test moves its registry itself.
     */
    @Test
    fun theProcessStopAfterTheActivityEndedEndsTheClaim() {
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        process.currentState = Lifecycle.State.RESUMED
        val clipboard = graph.clipboard
        compose.activity.onWindowFocusChanged(true)
        clipboard.copySecret("FAKE-test-value")
        assertTrue(clipboard.claimed, "copied with focus")

        compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        assertTrue(clipboard.claimed, "no focus loss came")
        process.currentState = Lifecycle.State.CREATED

        assertFalse(clipboard.claimed, "ended at the process's stop")
    }
}
