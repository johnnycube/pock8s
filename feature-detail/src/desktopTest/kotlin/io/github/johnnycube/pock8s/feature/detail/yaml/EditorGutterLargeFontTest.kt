package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The open block's numbers at twice the font size: one text holds them all, so a number that wraps pushes every number
 * below it off its line. Padded with spaces in a gutter measured in dp, a four-digit number (1,000 lines or more, or
 * 100 to 999 with the sign of a removal) needed about 62 dp and got 61. Each number must take exactly one line.
 */
@OptIn(ExperimentalTestApi::class)
class EditorGutterLargeFontTest {
    @Test
    fun aThousandLinesKeepOneNumberPerLine() = assertOneNumberPerLine(
        SectionYamlEditor(flat(1_005), onChange = {}).apply { openAt(1_000) },
    )

    @Test
    fun threeDigitsWithTheSignOfARemovalKeepOneNumberPerLine() {
        val text = flat(600)
        val editor = SectionYamlEditor(text, onChange = {})
        val kept = text.lines().filterIndexed { index, _ -> index + 1 !in 101..102 }.joinToString("\n")
        editor.removeLines(kept, listOf(101..102))
        editor.openAt(100)
        assertOneNumberPerLine(editor)
    }

    private fun assertOneNumberPerLine(editor: SectionYamlEditor) = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 1600,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) }
            }
        }
        waitForIdle()
        val lines = editor.openText()!!.removeSuffix("\n").lines().size
        // monoSmall's line height, 18 sp, at twice the font size.
        val oneLine = 18f * ScreenshotMatrix.LARGE_FONT_SCALE * density.density
        val height = onNodeWithTag(EDITOR_GUTTER_TAG, useUnmergedTree = true).fetchSemanticsNode().size.height
        assertTrue(height < (lines + 0.5f) * oneLine, "$lines numbers take $height px, one line is $oneLine")
    }

    private fun flat(lines: Int): String = (0 until lines).joinToString("\n", postfix = "\n") { "key-$it: value $it" }
}
