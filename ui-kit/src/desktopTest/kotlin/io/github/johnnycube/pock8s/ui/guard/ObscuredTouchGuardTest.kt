package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a guard around a block of a page that scrolls does with a tap and with a drag, under another app's window. */
@OptIn(ExperimentalTestApi::class)
class ObscuredTouchGuardTest {
    private var obscured = true
    private var taps = 0
    private val scroll = ScrollState(0)
    private val interactions = MutableInteractionSource()

    /** A block as the detail's actions: a button and room beside it in one guard, in a page longer than the window. */
    private fun page(block: DesktopComposeUiTest.() -> Unit) = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent {
            CompositionLocalProvider(LocalObscuredTouches provides ObscuredTouches { obscured }) {
                Pock8sTheme(ThemeVariant.DARK) {
                    Column(Modifier.verticalScroll(scroll)) {
                        Spacer(Modifier.height(100.dp))
                        ObscuredTouchGuard {
                            Column {
                                Button(
                                    onClick = { taps++ },
                                    modifier = Modifier.size(200.dp, 100.dp).testTag(BUTTON),
                                    interactionSource = interactions,
                                ) { Text("Restart") }
                                Spacer(Modifier.fillMaxWidth().height(100.dp).testTag(ROOM))
                            }
                        }
                        Spacer(Modifier.height(1_000.dp))
                    }
                }
            }
        }
        val seen = mutableListOf<Interaction>()
        val watching = CoroutineScope(Dispatchers.Unconfined).launch { interactions.interactions.collect { seen += it } }
        block()
        waitForIdle()
        watching.cancel()
        // The guard lets the press through and takes the release: the button must not stay pressed after it.
        val ended = seen.mapNotNull { (it as? PressInteraction.Cancel)?.press ?: (it as? PressInteraction.Release)?.press }
        assertEquals(seen.filterIsInstance<PressInteraction.Press>(), ended)
    }

    private fun DesktopComposeUiTest.assertRefusals(shown: Boolean) =
        onNodeWithTag(OBSCURED_TOUCH_TAG).run { if (shown) assertExists() else assertDoesNotExist() }

    private fun DesktopComposeUiTest.dragUpFrom(tag: String) = onNodeWithTag(tag).performTouchInput {
        down(center)
        repeat(6) { moveBy(Offset(0f, -10f)) }
        up()
    }

    @Test
    fun aTapIsRefusedAndTheReasonStaysUntilOneComesThrough() = page {
        onNodeWithTag(BUTTON).performTouchInput { click() }
        assertEquals(0, taps)
        assertRefusals(true)
        obscured = false
        onNodeWithTag(BUTTON).performTouchInput { click() }
        assertEquals(1, taps)
        assertRefusals(false)
    }

    /** A video call in a small window: the page still scrolls from its actions, and nothing says a tap was refused. */
    @Test
    fun aDragThatStartsOnTheControlScrollsThePage() = page {
        dragUpFrom(BUTTON)
        waitForIdle()
        assertTrue(scroll.value > 0, "the page did not scroll")
        assertEquals(0, taps)
        assertRefusals(false)
    }

    /** Where nothing scrolls, a finger that slides on the button still taps it, so it is refused as a tap is. */
    @Test
    fun aFingerThatSlidesWithinTheControlIsRefused() = page {
        val slide = {
            onNodeWithTag(BUTTON).performTouchInput {
                down(center)
                repeat(5) { moveBy(Offset(10f, 0f)) }
                up()
            }
        }
        slide()
        assertEquals(0, taps)
        assertRefusals(true)
        obscured = false
        slide()
        assertEquals(1, taps, "the same slide taps without a window over it")
    }

    /** The finger that scrolls does not open the way for a second one. */
    @Test
    fun aSecondFingerTapsNothingWhileTheFirstScrolls() = page {
        val scrollAndTap = {
            onNodeWithTag(ROOM).performTouchInput {
                down(0, center)
                repeat(5) { moveBy(0, Offset(0f, -8f)) }
            }
            onNodeWithTag(BUTTON).performTouchInput {
                down(1, center)
                up(1)
            }
            onNodeWithTag(ROOM).performTouchInput { up(0) }
        }
        scrollAndTap()
        assertEquals(0, taps)
        assertRefusals(true)
        obscured = false
        scrollAndTap()
        assertEquals(1, taps, "the same second finger taps without a window over it")
    }

    /** One moment under another window spoils the whole gesture, whatever its last event says. */
    @Test
    fun aGestureObscuredOnlyAtItsStartIsRefused() = page {
        onNodeWithTag(BUTTON).performTouchInput { down(center) }
        obscured = false
        onNodeWithTag(BUTTON).performTouchInput { up() }
        assertEquals(0, taps)
        assertRefusals(true)
    }

    private companion object {
        const val BUTTON = "button"
        const val ROOM = "room"
    }
}
