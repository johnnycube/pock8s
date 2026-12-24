package io.github.johnnycube.pock8s.app.security

import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.feature.terminal.TerminalFrame
import io.github.johnnycube.pock8s.feature.terminal.TerminalIdentity
import io.github.johnnycube.pock8s.feature.terminal.TerminalIntent
import io.github.johnnycube.pock8s.feature.terminal.TerminalPhase
import io.github.johnnycube.pock8s.feature.terminal.TerminalScreen
import io.github.johnnycube.pock8s.feature.terminal.TerminalScreenState
import io.github.johnnycube.pock8s.ui.guard.HoldToConfirmButton
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.guard.isObscured
import io.github.johnnycube.pock8s.ui.guard.rejectObscuredTouches
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.R])
class ObscuredTouchTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var clicks = 0
    private var rejections = 0

    private fun event(
        action: Int,
        downTime: Long,
        flags: Int,
        x: Float = 10f,
        y: Float = 10f,
        at: Long = SystemClock.uptimeMillis(),
    ): MotionEvent {
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coordinates = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
        }
        return MotionEvent.obtain(
            downTime, at, action, 1, arrayOf(properties), arrayOf(coordinates),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags,
        )
    }

    /** Sends a raw down and up through the view system, the way the platform delivers a real tap with its flags. */
    private fun tap(downFlags: Int, upFlags: Int = downFlags, x: Float = 10f, y: Float = 10f) {
        val root = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val downTime = SystemClock.uptimeMillis()
        compose.runOnUiThread {
            root.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, downTime, downFlags, x, y))
            root.dispatchTouchEvent(event(MotionEvent.ACTION_UP, downTime, upFlags, x, y))
        }
        compose.waitForIdle()
    }

    private fun showGuardedButton() {
        compose.setContent {
            Box(Modifier.fillMaxSize().rejectObscuredTouches { rejections++ }.clickable { clicks++ })
        }
        compose.waitForIdle()
    }

    @Test
    fun `reads both obscured flags`() {
        assertTrue(event(MotionEvent.ACTION_DOWN, 0, MotionEvent.FLAG_WINDOW_IS_OBSCURED).isObscured())
        assertTrue(event(MotionEvent.ACTION_DOWN, 0, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED).isObscured())
        assertFalse(event(MotionEvent.ACTION_DOWN, 0, 0).isObscured())
    }

    @Test
    fun `a clean tap clicks`() {
        showGuardedButton()
        tap(downFlags = 0)
        assertEquals(1, clicks)
        assertEquals(0, rejections)
    }

    @Test
    fun `a fully obscured tap is dropped and reported once`() {
        showGuardedButton()
        tap(downFlags = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertEquals(0, clicks)
        assertEquals(1, rejections)
    }

    @Test
    fun `a partially obscured tap is dropped`() {
        showGuardedButton()
        tap(downFlags = MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        assertEquals(0, clicks)
    }

    @Test
    fun `a tap that becomes obscured before release does not click`() {
        showGuardedButton()
        tap(downFlags = 0, upFlags = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertEquals(0, clicks)
        assertEquals(1, rejections)
    }

    private fun tapOn(label: String, flags: Int) {
        val at = compose.onNode(hasText(label) and hasClickAction()).fetchSemanticsNode().boundsInRoot.center
        tap(flags, x = at.x, y = at.y)
    }

    private fun showConfirmation(friction: Friction, onConfirm: () -> Unit) {
        compose.setContent {
            Pock8sTheme {
                WriteConfirmation(
                    target = WriteTarget("PRD", "prod-eu", Environment.PRODUCTION, "shop", "Pod", listOf("api-1")),
                    consequence = "The pod goes.",
                    action = ACTION,
                    friction = friction,
                    onConfirm = { onConfirm() },
                    onCancel = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /**
     * Review M5: on Android 11 a window over the confirmation could lead a tap to its button. The shared confirmation
     * refuses such a tap, says why above the button, and takes the next plain one.
     */
    @Test
    fun `a confirmation refuses an obscured tap and says why`() {
        var confirmed = 0
        showConfirmation(Friction.ConfirmSheet(holdToConfirm = false)) { confirmed++ }
        tapOn(ACTION, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        assertEquals(0, confirmed)
        val reason = compose.onNodeWithText("Another app is drawing over pock8s", substring = true)
        assertTrue(reason.fetchSemanticsNode().config.contains(SemanticsProperties.LiveRegion))
        tapOn(ACTION, 0)
        assertEquals(1, confirmed)
        reason.assertDoesNotExist()
    }

    @Test
    fun `an obscured hold confirms nothing and says why`() {
        var confirmed = 0
        compose.setContent { Pock8sTheme { HoldToConfirmButton(ACTION, onConfirmed = { confirmed++ }, Modifier.fillMaxSize()) } }
        compose.waitForIdle()
        for (flags in listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED, 0)) {
            val root = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            val down = SystemClock.uptimeMillis()
            compose.runOnUiThread { root.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, down, flags, y = 200f)) }
            compose.mainClock.advanceTimeBy(1_500)
            compose.runOnUiThread { root.dispatchTouchEvent(event(MotionEvent.ACTION_UP, down, flags, y = 200f, at = down + 1_200)) }
            compose.waitForIdle()
            if (flags != 0) {
                assertEquals(0, confirmed)
                compose.onNodeWithText("Another app is drawing over pock8s", substring = true).assertExists()
            }
        }
        assertEquals("the same hold without a window over it", 1, confirmed)
    }

    /** A paste of one line goes to the shell with the menu's tap, no question after it: that tap is refused too. */
    @Test
    fun `an obscured paste into the shell is refused in the menu`() {
        val pasted = mutableListOf<String>()
        compose.setContent {
            Pock8sTheme {
                TerminalScreen(
                    TerminalScreenState(TerminalIdentity("LAB", Environment.LAB, "shop", "api-1", "api"), TerminalPhase.Running),
                    TerminalFrame.blank(80, 24),
                    onIntent = { if (it is TerminalIntent.Paste) pasted += it.text },
                    onPaste = { "id" },
                )
            }
        }
        compose.onNodeWithTag("terminal-actions").performClick()
        for (flags in listOf(MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED, 0)) {
            // The menu is a window of its own, so the touch goes to the view that holds the item.
            val item = compose.onNodeWithTag("terminal-paste").fetchSemanticsNode()
            val at = item.boundsInRoot.center
            val view = (item.root as ViewRootForTest).view
            val down = SystemClock.uptimeMillis()
            compose.runOnUiThread {
                view.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, down, flags, at.x, at.y))
                view.dispatchTouchEvent(event(MotionEvent.ACTION_UP, down, flags, at.x, at.y))
            }
            compose.waitForIdle()
            if (flags != 0) {
                assertEquals(emptyList<String>(), pasted)
                compose.onNodeWithText("Another app is drawing over pock8s", substring = true).assertExists()
            }
        }
        assertEquals("the same tap without a window over it", listOf("id"), pasted)
    }

    private companion object {
        const val ACTION = "Delete pod api-1"
    }
}
