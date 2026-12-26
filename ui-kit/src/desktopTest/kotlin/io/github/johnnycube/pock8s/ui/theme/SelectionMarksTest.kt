package io.github.johnnycube.pock8s.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.chips.selectedRow
import io.github.johnnycube.pock8s.ui.testing.MARK_CONTRAST
import io.github.johnnycube.pock8s.ui.testing.contrastOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * What tells a selected row, a selected chip and an action from the rest besides their colour, on the drawn pixels: the bar of the
 * row, the wider edge of the chip, the line under a text action and the edge of an action in a row.
 */
@OptIn(ExperimentalTestApi::class)
class SelectionMarksTest {
    private fun drawn(theme: ThemeVariant, content: @Composable (Modifier) -> Unit): Pair<PixelMap, Color> {
        var found: Pair<PixelMap, Color>? = null
        var ground = Color.Unspecified
        runDesktopComposeUiTest(width = 300, height = 100, testTimeout = 5.minutes) {
            setContent {
                Pock8sTheme(theme) {
                    ground = Pock8sTheme.colors.canvas
                    Column(Modifier.background(ground).padding(8.dp)) { content(Modifier.testTag("it")) }
                }
            }
            found = onNodeWithTag("it").captureToImage().toPixelMap() to ground
        }
        return checkNotNull(found)
    }

    private fun PixelMap.clear(x: Int, y: Int, ground: Color) = contrastOf(this[x, y], ground) >= MARK_CONTRAST

    /** How many pixels from the left are clearly not the ground, in the middle of the height. */
    private fun PixelMap.leadingEdge(ground: Color): Int {
        val first = (0 until width).first { clear(it, height / 2, ground) }
        return (first until width).takeWhile { clear(it, height / 2, ground) }.size
    }

    @Test
    fun aSelectedRowHasABarAtItsLeadingEdge() = ThemeVariant.entries.forEach { theme ->
        fun row(selected: Boolean) = drawn(theme) { Text("web", it.fillMaxWidth().selectedRow(selected).padding(12.dp)) }
        val (selected, ground) = row(true)
        (0 until selected.height).forEach { y ->
            assertEquals(4, (0 until 12).count { selected.clear(it, y, ground) }, "$theme, line $y")
        }
        val (plain, _) = row(false)
        assertEquals(0, (0 until 12).count { plain.clear(it, plain.height / 2, ground) }, "$theme, not selected")
    }

    @Test
    fun theEdgeOfASelectedChipIsTwiceAsWide() = ThemeVariant.entries.forEach { theme ->
        val widths = listOf(true, false).map { selected ->
            val (chip, ground) = drawn(theme) { ToggleChip(selected, {}, { Text("Lab") }, it) }
            chip.leadingEdge(ground)
        }
        assertEquals(listOf(2, 1), widths, "$theme, selected and not")
    }

    @Test
    fun aTextActionHasALineUnderIt() = ThemeVariant.entries.forEach { theme ->
        val (action, ground) = drawn(theme) { TextAction({}, it) { Text("Now") } }
        // No letter here goes below the line of writing, so a long run of ink in the lower half is the line.
        val longest = (action.height / 2 until action.height).maxOf { y -> (0 until action.width).count { action.clear(it, y, ground) } }
        assertTrue(longest >= 20, "$theme: the longest line has $longest pixels")
    }

    @Test
    fun anActionInARowHasAnEdge() = ThemeVariant.entries.forEach { theme ->
        val (action, ground) = drawn(theme) { RowAction({}, it) { Text("Now") } }
        assertEquals(1, action.leadingEdge(ground), "$theme")
    }
}
