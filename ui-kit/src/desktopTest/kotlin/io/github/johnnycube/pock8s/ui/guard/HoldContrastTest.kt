package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.testing.AtPhoneDensity
import io.github.johnnycube.pock8s.ui.testing.TEXT_CONTRAST
import io.github.johnnycube.pock8s.ui.testing.contrastOf
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes

/**
 * The words of a hold-to-confirm button are readable at every step of the hold, on both sides of the fill's edge, which
 * runs through the middle of them. Measured on what is drawn, in every theme, for both fills and on every ground a button
 * stands on: at rest, a third and two thirds of the way, half way, and full.
 */
@OptIn(ExperimentalTestApi::class)
class HoldContrastTest {
    @Test
    fun theWordsAreReadableWhileTheButtonFills() {
        val tooFaint = mutableListOf<String>()
        for (theme in ThemeVariant.entries) {
            val colors = Pock8sColors.of(theme)
            for (destructive in listOf(true, false)) {
                for ((name, ground) in listOf("canvas" to colors.canvas, "surface" to colors.surface, "raised" to colors.raised)) {
                    runDesktopComposeUiTest(width = 480, height = 300, testTimeout = 5.minutes) {
                        setContent {
                            Pock8sTheme(theme) {
                                AtPhoneDensity {
                                    Box(Modifier.background(ground).padding(8.dp)) {
                                        HoldToConfirmButton(LABEL, {}, Modifier.testTag(TAG), destructive)
                                    }
                                }
                            }
                        }
                        mainClock.autoAdvance = false
                        val fill = if (destructive) colors.status(HealthState.FAILED) else colors.accent
                        fun measure(step: String, sides: Int) {
                            val found = contrasts(fill)
                            assertTrue(found.size == 2 * sides, "$theme $step: two lines on $sides sides of the edge, not ${found.keys}")
                            found.filterValues { it < TEXT_CONTRAST }.forEach { (where, ratio) ->
                                val kind = if (destructive) "destructive" else "plain"
                                tooFaint += "$theme, $kind on $name, $step, $where: ${(ratio * 100).toInt() / 100.0}"
                            }
                        }
                        measure("at rest", sides = 1)
                        onNodeWithTag(TAG).performTouchInput { down(center) }
                        // The first frame starts the fill's clock.
                        mainClock.advanceTimeByFrame()
                        for (percent in listOf(33, 50, 67)) {
                            mainClock.advanceTimeBy(if (percent == 33) 330 else 170)
                            measure("about $percent %", sides = 2)
                        }
                        mainClock.advanceTimeBy(500)
                        measure("full", sides = 1)
                    }
                }
            }
        }
        if (tooFaint.isNotEmpty()) fail("Below $TEXT_CONTRAST:1:\n" + tooFaint.joinToString("\n"))
    }

    /** Label and hint, each on the filled and on the empty side, as far as it has a stroke there. */
    private fun DesktopComposeUiTest.contrasts(fill: Color): Map<String, Double> {
        val button = onNodeWithTag(TAG)
        val pixels = button.captureToImage().toPixelMap()
        val at = button.fetchSemanticsNode().boundsInRoot
        // A screen reader is told the button's name alone; a test finds the words that are drawn, the hints one over the other.
        val lines = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().groupBy { it.boundsInRoot.top }.values
        assertTrue(lines.size == 2, "the label and the hint, not ${lines.size} lines")
        return buildMap {
            lines.forEach { hints ->
                val line = hints.maxBy { it.boundsInRoot.width }
                val bounds = pixels.inked(line.boundsInRoot.translate(-at.left, -at.top))
                // Above the words the fill and the tint are bare: there each column says which side it is on.
                val (filled, empty) = (bounds.left.toInt() until bounds.right.toInt()).partition { pixels[it, BARE_ROW] == fill }
                val text = line.config[SemanticsProperties.Text].joinToString { it.text }
                // Without the column the edge runs through.
                if (filled.size > MARGIN) put("'$text' on the fill", pixels.part(bounds, filled.dropLast(MARGIN)))
                if (empty.size > MARGIN) put("'$text' on the tint", pixels.part(bounds, empty.drop(MARGIN)))
            }
        }
    }

    /** [room] without the empty columns at its sides: a shorter hint takes only its middle. */
    private fun PixelMap.inked(room: Rect): Rect {
        val rows = room.top.toInt() until room.bottom.toInt()
        val columns = (room.left.toInt() until room.right.toInt()).filter { x ->
            rows.any { y -> contrastOf(this[x, y], this[x, BARE_ROW]) > INK }
        }
        return Rect(columns.first().toFloat(), room.top, columns.last() + 1f, room.bottom)
    }

    private fun PixelMap.part(bounds: Rect, columns: List<Int>): Double {
        val rows = bounds.top.toInt() until bounds.bottom.toInt()
        val ground = this[columns.first(), BARE_ROW]
        return columns.maxOf { x -> rows.maxOf { y -> contrastOf(this[x, y], ground) } }
    }

    private companion object {
        const val TAG = "hold"
        const val LABEL = "Delete pod"
        const val BARE_ROW = 12
        const val MARGIN = 6

        /** A stroke, and no edge of the fill. */
        const val INK = 2.0
    }
}
