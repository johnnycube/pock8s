package io.github.johnnycube.pock8s.ui.diff

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.edit.LineDiff
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.yaml.MaskedChip
import io.github.johnnycube.pock8s.ui.yaml.YamlHighlighter
import io.github.johnnycube.pock8s.ui.yaml.render
import io.github.johnnycube.pock8s.ui.yaml.tokenStyles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The line diffs of the edit, the apply and the Helm revisions (M4-1, M7-5): a sign beside every changed line, each line one
 * stop for a screen reader that says what happened to it, folded runs counted and a cut diff saying how much is left.
 */
@OptIn(ExperimentalTestApi::class)
class LineDiffViewsTest {
    private val variant = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.LIGHT)
    private val before = (1..12).map { "key$it: $it" }
    private val after = before.toMutableList().apply {
        set(5, "key6: six")
        add(9, "added: yes")
    }
    private val lines = LineDiff.folded(LineDiff.of(before, after))

    @Test
    fun theUnifiedDiffSaysEachChangeInWords() = runDesktopComposeUiTest(variant.size.width, variant.size.height) {
        setContent { Themed(variant) { UnifiedLineDiff(lines, truncated = 7) { AnnotatedString(it) } } }

        onNodeWithTag(DiffTags.LINES).assertIsDisplayed()
        val spoken = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }
        assertTrue(spoken.any { it.startsWith("Removed, line 6") && it.endsWith("key6: 6") }, "$spoken")
        assertTrue(spoken.any { it.startsWith("Added, line 6") && it.endsWith("key6: six") }, "$spoken")
        assertTrue(lines.any { it is DiffLine.Skipped })
        onNodeWithText("7 more lines", substring = true).assertIsDisplayed()
        onNodeWithText("unchanged lines", substring = true).assertIsDisplayed()
    }

    @Test
    fun theSideBySideDiffPairsAChangeWithItsNewVersion() = runDesktopComposeUiTest(variant.size.width, variant.size.height) {
        val rows = LineDiff.sideBySide(lines)
        setContent { Themed(variant) { SideBySideLineDiff(rows, truncated = 0) { AnnotatedString(it) } } }

        onNodeWithTag(DiffTags.SIDE).assertIsDisplayed()
        assertEquals(1, rows.count { it.left is DiffLine.Removed && it.right is DiffLine.Added }, "a change sits beside its new version")
        assertTrue(rows.any { it.left == null && it.right is DiffLine.Added }, "an added line has nothing on its left")
    }

    /** A diff at the cap of 3,000 lines draws its first lines at once and the others as the user asks, never all in one frame. */
    @Test
    fun aLongDiffIsDrawnInParts() = runDesktopComposeUiTest(variant.size.width, variant.size.height) {
        val long = (0 until 3_000).map { DiffLine.Added(it, "key$it: $it") }
        var drawn = 0
        setContent {
            Themed(variant) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    UnifiedLineDiff(long, truncated = 5) {
                        SideEffect { drawn++ }
                        AnnotatedString(it)
                    }
                }
            }
        }
        waitForIdle()
        assertTrue(drawn in 1..300, "$drawn lines drawn in the first frame")
        onNodeWithText("2750 left", substring = true).assertExists()
        onNodeWithText("… 5 more lines").assertDoesNotExist()

        onNodeWithTag(DiffTags.MORE).performScrollTo().performClick()
        waitForIdle()
        assertTrue(drawn <= 600, "$drawn lines drawn after one tap")
        onNodeWithText("2500 left", substring = true).assertExists()
    }

    @Test
    fun aLongSideBySideDiffIsDrawnInParts() = runDesktopComposeUiTest(variant.size.width, variant.size.height) {
        val long = LineDiff.sideBySide((0 until 600).map { DiffLine.Added(it, "key$it: $it") })
        setContent {
            Themed(variant) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SideBySideLineDiff(long, truncated = 5) { AnnotatedString(it) }
                }
            }
        }
        repeat(2) { onNodeWithTag(DiffTags.MORE).performScrollTo().performClick() }
        waitForIdle()
        onNodeWithTag(DiffTags.MORE).assertDoesNotExist()
        onNodeWithText("… 5 more lines").assertExists()
    }

    @Test
    fun aMaskedTokenIsDrawnAsItsChipNeverItsCharacters() = runDesktopComposeUiTest(variant.size.width, variant.size.height) {
        var drawn = ""
        setContent {
            Themed(variant) {
                val styles = tokenStyles()
                val line = YamlHighlighter.highlight(
                    listOf("  password: ⟪masked:0123456789abcdef0123456789abcdef:0⟫ # \u202Eevil"),
                ).single()
                drawn = render(line, styles, SpanStyle(), MaskedChip("sealed", SpanStyle())).text
            }
        }
        waitForIdle()
        assertTrue("sealed" in drawn && "masked" !in drawn, drawn)
        assertTrue("\u202E" !in drawn.drop(1).dropLast(1), "a bidi override is escaped: $drawn")
    }
}
