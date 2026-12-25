package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import io.github.johnnycube.pock8s.feature.clusters.common.SecretFormField
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A pasted kubeconfig stays hidden, and a large one is not laid out at all: a dot for each of 390,000 characters kept a
 * phone's main thread busy for half a minute.
 */
class HiddenTextTest {
    private var text by mutableStateOf("")
    private var typed by mutableStateOf(0)

    private fun field(block: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            SecretFormField(
                value = text,
                typed = typed,
                onChange = { new, edit ->
                    text = new
                    typed = edit
                },
                label = "Kubeconfig",
                tag = FIELD,
                singleLine = false,
            )
        }) { block() }

    private fun DesktopComposeUiTest.laidOut(): Int {
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithTag(FIELD).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single().layoutInput.text.length
    }

    private fun DesktopComposeUiTest.masked() =
        onNodeWithTag(FIELD).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Password) != null

    @Test
    fun `a large text is told by its size and not laid out`() = field {
        onNodeWithTag(FIELD).performTextInput("token: abc\n".repeat(35_000))
        waitForIdle()
        assertEquals(385_000, text.length)
        assertTrue(laidOut() < 100, "laid out ${laidOut()} characters")
        onNodeWithTag(FIELD).assert(hasText("385000 characters pasted"))
    }

    @Test
    fun `a pasted text that is cleared makes way for typing`() = field {
        onNodeWithTag(FIELD).requestFocus()
        onNodeWithTag(FIELD).performTextInput("x".repeat(100_000))
        waitForIdle()
        onNodeWithContentDescription("Clear the pasted text").performClick()
        waitForIdle()
        assertEquals("", text)
        onNodeWithTag(FIELD).assertIsFocused().performTextInput("abc")
        assertEquals("abc", text)
        assertTrue(masked())
    }

    @Test
    fun `what is typed and a small paste stay dots that can be changed`() = field {
        onNodeWithTag(FIELD).performTextInput("x".repeat(4_000))
        onNodeWithTag(FIELD).performTextInput("y")
        waitForIdle()
        assertEquals(4_001, text.length)
        assertEquals(4_001, laidOut())
        assertTrue(masked())
    }

    private companion object {
        const val FIELD = "field"
    }
}
