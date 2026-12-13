package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.johnnycube.pock8s.feature.detail.DetailFixtures
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Emulator check S10: at twice the font size the YAML view's line numbers sat at the bottom of each tall row and read as
 * the next line's number. The number, padded with spaces to the gutter's digits, wrapped at a space in a gutter measured
 * in dp, so it fell to the row's second line. It now stands on one line, level with the first line of its YAML line.
 * Measured on the YAML tab as the large-font golden draws it, after the app's fonts are in.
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
        assertEquals("1", gutter.config[SemanticsProperties.Text].single().text.trim())
        val height = gutter.boundsInRoot.height
        assertTrue(height < oneLine * 1.5f, "the number takes $height px, one line is $oneLine")
        // Drawn whole on one line: not wrapped, and not cut to a first line that holds only padding.
        val layouts = mutableListOf<TextLayoutResult>()
        gutter.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(1, layout.lineCount, "the number on one line")
        assertTrue(!layout.hasVisualOverflow, "the number drawn whole")
        assertTrue(abs(gutter.boundsInRoot.top - line.boundsInRoot.top) < 1f, "level with its line's first line")
        assertTrue(line.boundsInRoot.height > oneLine * 1.5f, "the YAML line wraps: ${line.boundsInRoot.height} px")
    }
}
