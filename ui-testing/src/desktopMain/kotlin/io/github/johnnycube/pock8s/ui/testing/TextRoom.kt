package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntSize
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import kotlin.math.roundToInt
import kotlin.test.assertTrue

/**
 * Whether a text of the cluster in a fixed-width font stands whole. Its semantics carry the text and no layout, so the
 * characters its node has room for are counted.
 */
@OptIn(ExperimentalTestApi::class)
class TextRoom(fontScale: Float, style: @Composable () -> TextStyle) {
    private var character = IntSize.Zero

    init {
        ScreenshotMatrix.renderWindow(800, 200, fontScale = fontScale, content = { WholeUntrustedText(SAMPLE, style = style()) }) {
            val size = onNodeWithText(SAMPLE, useUnmergedTree = true).fetchSemanticsNode().size
            character = IntSize(size.width / SAMPLE.length, size.height)
        }
    }

    /** Every node of [text] that [matcher] finds has the lines the text needs; there is at least one. */
    fun assertWhole(test: DesktopComposeUiTest, text: String, matcher: SemanticsMatcher = ANY) {
        val exactly = SemanticsMatcher("reads '$text'") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
        }
        val nodes = test.onAllNodes(exactly and matcher, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty(), "no node reads '$text'")
        nodes.forEach { node ->
            val lines = (node.size.height.toFloat() / character.height).roundToInt()
            val room = (node.size.width / character.width) * lines
            assertTrue(room >= text.length, "room for $room of ${text.length} characters on $lines lines: $text")
        }
    }

    private companion object {
        const val SAMPLE = "0123456789"
        val ANY = SemanticsMatcher("any") { true }
    }
}

/**
 * Whether the node of one of the app's own texts, whose semantics carry their layout, has the size the whole text takes on one
 * line. Measured again without a limit: the layout that the semantics hand out is made for the node's size.
 */
fun SemanticsNode.standsOnOneLine(): Boolean {
    val layouts = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
    val input = layouts.single().layoutInput
    val whole = TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection)
        .measure(input.text, input.style, softWrap = false)
        .size
    return size.width >= whole.width - 1 && size.height < 2 * whole.height
}
