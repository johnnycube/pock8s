package io.github.johnnycube.pock8s.app.guard

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.FLAG_CANCELED
import android.view.KeyEvent.KEYCODE_ENTER
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import io.github.johnnycube.pock8s.ui.guard.HoldToConfirmButton
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import android.view.KeyEvent as AndroidKeyEvent

/**
 * The hold to confirm on Android's own key events (spec, "Production guard rails"): the times, the repeat count and the
 * canceled flag that the input system stamped decide, not when the app came to the event. `HoldToConfirmTest` in ui-kit
 * covers the rest with the stamps a desktop test gives. A plain application: the composable alone, without the app's
 * window policy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class AndroidHoldKeysTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var confirmed = 0

    /** The uptime once the button has the focus: a press after it began on the button. */
    private var focused = 0L

    private fun setUp() {
        compose.setContent { Pock8sTheme { HoldToConfirmButton(ACTION, onConfirmed = { confirmed++ }) } }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription(ACTION).requestFocus()
        compose.mainClock.advanceTimeBy(100)
        focused = SystemClock.uptimeMillis()
    }

    /** Sends a key event whose press began at [down] and that happened at [at], both in uptime milliseconds. */
    private fun send(action: Int, down: Long, at: Long, repeat: Int = 0, flags: Int = 0) {
        val event = AndroidKeyEvent(down, at, action, KEYCODE_ENTER, repeat, 0, 1, 0, flags)
        compose.onNodeWithContentDescription(ACTION).performKeyPress(KeyEvent(event))
    }

    /** The app comes to each event 1.5 s after the press: only the stamps count. */
    private fun hold(down: Long, up: Long, flags: Int = 0) {
        send(ACTION_DOWN, down, down)
        compose.mainClock.advanceTimeBy(1_500)
        send(ACTION_UP, down, up, flags = flags)
        compose.mainClock.advanceTimeBy(500)
    }

    @Test
    fun aReleaseStampedBeforeTheSecondDoesNotConfirm() {
        setUp()
        hold(down = 10_000, up = 10_922)
        hold(down = 20_000, up = 20_999)
        assertEquals(0, confirmed)
        hold(down = 30_000, up = 31_000)
        assertEquals(1, confirmed)
    }

    @Test
    fun aCanceledReleaseDoesNotConfirm() {
        setUp()
        hold(down = 10_000, up = 12_000, flags = FLAG_CANCELED)
        assertEquals(0, confirmed)
    }

    /** A press that began elsewhere, before the button had the focus: its repeats come here, then its release. */
    @Test
    fun aRepeatBeginsNoHold() {
        setUp()
        val down = focused - 10
        send(ACTION_DOWN, down = down, at = down + 500, repeat = 1)
        compose.mainClock.advanceTimeBy(1_500)
        send(ACTION_DOWN, down = down, at = down + 2_000, repeat = 30)
        send(ACTION_UP, down = down, at = down + 2_100)
        compose.mainClock.advanceTimeBy(500)
        assertEquals(0, confirmed)
    }

    /**
     * After a touch, ViewRootImpl may take the first key down of Enter to leave touch mode, and only the repeats come here
     * (review F3). A press that began on the button holds from its first repeat on, and is judged from there.
     */
    @Test
    fun theRepeatsOfAPressBegunHereHold() {
        setUp()
        for ((down, released) in listOf(focused + 10 to 1_400L, focused + 5_000 to 1_600L)) {
            send(ACTION_DOWN, down = down, at = down + 500, repeat = 1)
            compose.mainClock.advanceTimeBy(1_500)
            send(ACTION_DOWN, down = down, at = down + 1_000, repeat = 10)
            send(ACTION_UP, down = down, at = down + released)
            compose.mainClock.advanceTimeBy(500)
        }
        assertEquals(1, confirmed, "only the release a second after the first repeat confirms")
    }

    @Test
    fun theRepeatsOfTheHeldKeyKeepItsHold() {
        setUp()
        send(ACTION_DOWN, down = 10_000, at = 10_000)
        compose.mainClock.advanceTimeBy(500)
        for (count in 1..10) send(ACTION_DOWN, down = 10_000, at = 10_400 + 50L * count, repeat = count)
        compose.mainClock.advanceTimeBy(700)
        send(ACTION_UP, down = 10_000, at = 11_100)
        compose.mainClock.advanceTimeBy(500)
        assertEquals(1, confirmed)
    }

    private companion object {
        const val ACTION = "Scale deployment web"
    }
}
