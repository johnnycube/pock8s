package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.ui.testing.NonLinearFontScale
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Emulator check S11: at the largest font size of Android 14 and newer, which grows large text less than small text, the
 * YAML tab cut four-digit line numbers to three ('101' for 1011) and the editor's open block wrapped every number over
 * two rows ('104' / '8'), so the numbers drifted from their lines. The gutters were measured in sp: 44 sp became about
 * 50 dp while the 13 sp numbers in it became 25 dp. The desktop tests at a doubled scale saw them whole. Here the font is
 * scaled as on the phone ([NonLinearFontScale]), on the 320 dp phone of the check.
 */
@OptIn(ExperimentalTestApi::class)
class YamlGutterNonLinearFontTest {
    @Test
    fun theYamlTabsWidestNumbersStandWholeOnOneLine() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 900,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        // The tab's numbers of S11 (1011, 1111), the widest of four digits, and, in the editor, a removal's sign before three.
        val rows = listOf(Triple(1_011, 4, false), Triple(1_111, 4, false), Triple(9_999, 4, false), Triple(999, 4, true))
        setContent {
            CompositionLocalProvider(LocalDensity provides NonLinearFontScale(LocalDensity.current.density)) {
                Themed(compactLight) {
                    Column(Modifier.width(ScreenshotMatrix.LARGE_FONT_WIDTH.dp)) {
                        rows.forEach { (number, digits, removed) ->
                            YamlLineRow(
                                number = number,
                                digits = digits,
                                text = AnnotatedString("  key-$number: value $number"),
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

    @Test
    fun theEditorsOpenBlockOfAThousandLinesKeepsOneNumberPerLine() = assertOneNumberPerLine(
        SectionYamlEditor(flat(1_111), onChange = {}).apply { openAt(1_000) },
    )

    @Test
    fun theEditorsOpenBlockWithTheSignOfARemovalKeepsOneNumberPerLine() {
        val text = flat(600)
        val editor = SectionYamlEditor(text, onChange = {})
        val kept = text.lines().filterIndexed { index, _ -> index + 1 !in 101..102 }.joinToString("\n")
        editor.removeLines(kept, listOf(101..102))
        editor.openAt(100)
        assertOneNumberPerLine(editor)
    }

    /** The YAML tab of S11's 1,111-line ConfigMap at line 1,000, as the phone scales the font. */
    @Test
    fun yamlTabAtLineOneThousand() = ScreenshotMatrix.captureLargeFont("yaml-gutter-non-linear", height = 640, nonLinear = true) {
        val document = remember { YamlDocument.parse(flat(1_111)) }
        val state = remember { YamlViewerState(emptySet(), "", 0, LazyListState(firstVisibleItemIndex = 1_000)) }
        YamlViewer(document, onCopy = {}, state = state)
    }

    /** Edit YAML on the same object with the block around line 1,000 open, as the phone scales the font. */
    @Test
    fun editorBlockAtLineOneThousand() = ScreenshotMatrix.captureLargeFont("editor-gutter-non-linear", height = 900, nonLinear = true) {
        val editor = remember { SectionYamlEditor(flat(1_111), onChange = {}).apply { openAt(1_000) } }
        editor.Content(Modifier.fillMaxSize())
    }

    private fun assertOneNumberPerLine(editor: SectionYamlEditor) = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 1600,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val scaled = NonLinearFontScale(density.density)
        setContent {
            CompositionLocalProvider(LocalDensity provides scaled) {
                Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) }
            }
        }
        waitForIdle()
        val lines = editor.openText()!!.removeSuffix("\n").lines().size
        // The block's field does not wrap its lines: one of its lines is the height a number may take.
        val field = onNodeWithTag(EDITOR_SECTION_TAG, useUnmergedTree = true).fetchSemanticsNode().size.height
        val oneLine = field.toFloat() / lines
        val height = onNodeWithTag(EDITOR_GUTTER_TAG, useUnmergedTree = true).fetchSemanticsNode().size.height
        assertTrue(height < (lines + 0.5f) * oneLine, "$lines numbers take $height px, one line is $oneLine")
    }

    /** Drawn whole on one line: not wrapped, not cut. */
    private fun assertDrawnWholeOnOneLine(config: SemanticsConfiguration, number: String) {
        assertEquals(number, config[SemanticsProperties.Text].single().text.trim())
        val layouts = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(1, layout.lineCount, "$number on one line")
        assertTrue(!layout.hasVisualOverflow, "$number drawn whole")
    }

    private fun flat(lines: Int): String = (0 until lines).joinToString("\n", postfix = "\n") { "key-$it: value $it" }
}
