package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.detail.DetailFixtures
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression, seen on an emulator: at twice the font size the YAML view's line numbers sat at the bottom of each tall
 * row and read as the next line's number. The number, padded with spaces to the gutter's digits, wrapped at a space in
 * a gutter measured in dp, so it fell to the row's second line. It now stands on one line, level with the first line of
 * its YAML line. Measured on the YAML tab as the large-font golden draws it, after the app's fonts are in.
 */
@OptIn(ExperimentalTestApi::class)
class YamlLineNumberLargeFontTest {
    @Test
    fun atTwiceTheFontSizeTheNumberStandsOnTheFirstLineOfItsRow() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 1600,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val state = DetailFixtures.deploymentYaml()
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) }
            }
        }
        waitForIdle()
        // monoSmall's line height, 18 sp, at twice the font size.
        val oneLine = 18f * ScreenshotMatrix.LARGE_FONT_SCALE * density.density
        val cells = onNodeWithTag(yamlLineTag(0)).fetchSemanticsNode().children
        val gutter = cells.first()
        val line = cells.last()
        val height = gutter.boundsInRoot.height
        assertTrue(height < oneLine * 1.5f, "the number takes $height px, one line is $oneLine")
        assertDrawnWholeOnOneLine(gutter.config, "1")
        assertTrue(abs(gutter.boundsInRoot.top - line.boundsInRoot.top) < 1f, "level with its line's first line")
        assertTrue(line.boundsInRoot.height > oneLine * 1.5f, "the YAML line wraps: ${line.boundsInRoot.height} px")
    }

    /**
     * The widest numbers a gutter of two and of four digits holds: 27 of the YAML tab's 27 lines, 1,000 and more, and,
     * in the editor, where the digits count the sign, a removal's sign before a three-digit number.
     */
    @Test
    fun atTwiceTheFontSizeTheWidestNumbersStandWholeOnOneLine() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 900,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val rows = listOf(Triple(27, 2, false), Triple(1_000, 4, false), Triple(9_999, 4, false), Triple(999, 4, true))
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(compactLight) {
                    Column(Modifier.width(ScreenshotMatrix.LARGE_FONT_WIDTH.dp)) {
                        rows.forEach { (number, digits, removed) ->
                            YamlLineRow(
                                number = number,
                                digits = digits,
                                text = AnnotatedString("  name: a-name"),
                                fold = null,
                                folded = null,
                                background = Color.Transparent,
                                style = Pock8sTheme.type.monoSmall,
                                onToggle = null,
                                modifier = Modifier.testTag("row-$number"),
                                removedHere = removed,
                            )
                        }
                    }
                }
            }
        }
        waitForIdle()
        rows.forEach { (number, _, removed) ->
            val gutter = onNodeWithTag("row-$number").fetchSemanticsNode().children.first()
            assertDrawnWholeOnOneLine(gutter.config, (if (removed) "−" else "") + number)
        }
    }

    /** Drawn whole on one line: not wrapped, not cut, and not cut to a first line that holds only padding. */
    private fun assertDrawnWholeOnOneLine(config: SemanticsConfiguration, number: String) {
        assertEquals(number, config[SemanticsProperties.Text].single().text.trim())
        val layouts = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(1, layout.lineCount, "$number on one line")
        assertTrue(!layout.hasVisualOverflow, "$number drawn whole")
    }
}
