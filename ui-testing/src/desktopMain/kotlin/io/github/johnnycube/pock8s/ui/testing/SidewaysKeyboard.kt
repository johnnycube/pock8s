package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.assertTrue

/**
 * A phone held sideways, as measured with Gboard: 52 dp of status bar, a dock of 86 and a keyboard of 254 over 411 in all, so
 * that 105 dp of a screen are seen while the user types.
 */
@OptIn(ExperimentalTestApi::class)
class SidewaysKeyboard {
    private var covered by mutableStateOf(0)

    /** One object whose height changes, as the platform's is. */
    private val keyboard = object : WindowInsets {
        override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0

        override fun getTop(density: Density) = 0

        override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0

        override fun getBottom(density: Density) = with(density) { covered.dp.roundToPx() }
    }

    fun render(fontScale: Float = 1f, content: @Composable (WindowInsets) -> Unit, block: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.renderWindow(923, 411, fontScale = fontScale, content = {
            Column(Modifier.fillMaxSize().padding(top = STATUS_BAR)) {
                Box(Modifier.weight(1f)) { content(keyboard) }
                Box(Modifier.fillMaxWidth().height(86.dp))
            }
        }, block = block)

    /** A tap in the [field]. */
    fun DesktopComposeUiTest.typesIn(field: SemanticsNodeInteraction) {
        field.requestFocus()
        opens()
    }

    /** For a field of something over the screen, such as the palette. */
    fun DesktopComposeUiTest.opens() {
        covered = 254
        waitForIdle()
    }

    fun DesktopComposeUiTest.closes() {
        covered = 0
        waitForIdle()
    }

    /** All of it, from its upper to its lower edge, is above the keyboard and below the status bar. */
    fun assertInSight(what: String, node: SemanticsNodeInteraction): DpRect =
        node.assertIsDisplayed().getUnclippedBoundsInRoot().also {
            val seen = it.top >= STATUS_BAR && it.bottom <= KEYBOARD
            assertTrue(seen, "$what: ${it.top} to ${it.bottom}, in sight are $STATUS_BAR to $KEYBOARD")
        }

    companion object {
        val STATUS_BAR = 52.dp

        /** Where the open keyboard begins. */
        val KEYBOARD = 157.dp
    }
}
