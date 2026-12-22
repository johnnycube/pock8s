package io.github.johnnycube.pock8s.app.guard

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.github.johnnycube.pock8s.ui.guard.HoldToConfirmButton
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * The hold to confirm on Android's own touch events, sent through the view system (spec, "Production guard rails"). A
 * touch the platform cancels reaches the button as a release that Compose has already consumed, stamped with the time
 * of the last move: a second after the press if the finger moved then. It must confirm nothing (review F1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class AndroidHoldTouchTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var confirmed = 0

    private fun setUp() {
        compose.setContent { Pock8sTheme { HoldToConfirmButton(ACTION, onConfirmed = { confirmed++ }, Modifier.fillMaxSize()) } }
        compose.waitForIdle()
    }

    private fun event(action: Int, downTime: Long, at: Long, x: Float): MotionEvent {
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coordinates = MotionEvent.PointerCoords().apply {
            this.x = x
            y = 40f
            pressure = 1f
            size = 1f
        }
        return MotionEvent.obtain(
            downTime, at, action, 1, arrayOf(properties), arrayOf(coordinates), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }

    /** A press, a small move [movedAfter] the press, and then [end] [endedAfter] the press, in milliseconds. */
    private fun touch(movedAfter: Long, end: Int, endedAfter: Long) {
        val root = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val down = SystemClock.uptimeMillis()
        compose.runOnUiThread { root.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, down, down, x = 40f)) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.runOnUiThread {
            root.dispatchTouchEvent(event(MotionEvent.ACTION_MOVE, down, down + movedAfter, x = 42f))
            root.dispatchTouchEvent(event(end, down, down + endedAfter, x = 42f))
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    @Test
    fun aCanceledTouchDoesNotConfirm() {
        setUp()
        touch(movedAfter = 1_100, end = MotionEvent.ACTION_CANCEL, endedAfter = 1_200)
        assertEquals(0, confirmed)
    }

    /** The same touch let go: the events sent this way do reach the button and are judged by their times. */
    @Test
    fun theSameTouchLetGoConfirmsByItsTimes() {
        setUp()
        touch(movedAfter = 500, end = MotionEvent.ACTION_UP, endedAfter = 920)
        assertEquals(0, confirmed)
        touch(movedAfter = 1_100, end = MotionEvent.ACTION_UP, endedAfter = 1_200)
        assertEquals(1, confirmed)
    }

    private companion object {
        const val ACTION = "Scale deployment web"
    }
}
