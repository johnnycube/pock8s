package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.johnnycube.pock8s.feature.detail.Budget
import io.github.johnnycube.pock8s.feature.detail.assertComposesOnScreenOnly
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.expandedDark
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.MaskedTokens
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.feature.detail.yaml.editorLineTag
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration

/** The editor on screen: the token lock, the keystroke budget, and the screen following each edit. */
@OptIn(ExperimentalTestApi::class)
class EditInteractionTest {
    private val nonce = "0123456789abcdef0123456789abcdef"
    private val token = "${MaskedTokens.MARKER}$nonce:0${MaskedTokens.CLOSE}"
    private val secret = "apiVersion: v1\nkind: Secret\ndata:\n  password: $token\n  user: plain\n"

    private fun DesktopComposeUiTest.fieldText(): String =
        onNodeWithTag(EDITOR_SECTION_TAG).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** A masked value's token cannot be typed into, cut short or pasted; it can be deleted whole (design 3.3). */
    @Test
    fun aMaskedValueCanOnlyBeDeletedWhole() = uiTest(compactLight) {
        var changes = 0
        val editor = SectionYamlEditor(secret, onChange = { changes++ })
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val field = onNodeWithTag(EDITOR_SECTION_TAG)

        // The field holds the lines; the document's last line break stays after it. (Its semantics show the
        // brackets as drawn, so the test reads the field's own text.)
        val shown = editor.openText()!!
        assertEquals(secret.dropLast(1), shown)
        field.performTextReplacement(shown.replace(":0${MaskedTokens.CLOSE}", ":1${MaskedTokens.CLOSE}"))
        assertEquals(secret, editor.text, "changed inside")
        field.performTextReplacement(shown + "\n  copy: $token")
        assertEquals(secret, editor.text, "pasted")
        field.performTextReplacement(shown.replace(token, token.dropLast(3)))
        assertEquals(secret, editor.text, "cut short")
        assertEquals(0, changes)

        field.performTextReplacement(shown.replace("  password: $token\n", ""))
        waitForIdle()
        assertEquals(secret.replace("  password: $token\n", ""), editor.text, "deleted whole")
        field.performTextReplacement(fieldText().replace("user: plain", "user: admin"))
        waitForIdle()
        assertTrue(editor.text.contains("user: admin"))
        assertEquals(2, changes)
    }

    /** A tap on a line of a large document opens its block; the rest stays a list of read-only lines. */
    @Test
    fun aTapOpensTheBlockOfTheLine() = uiTest(compactLight) {
        val editor = SectionYamlEditor(YamlSamples.large(2_000), onChange = {})
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        onNodeWithText("Tap a line to edit its block.").assertExists()
        onNodeWithTag(editorLineTag(3)).performClick()
        waitForIdle()
        val open = fieldText()
        assertTrue(open.lines().size in 2..150, "one block of at most 150 lines, not ${open.lines().size}")
        assertComposesOnScreenOnly("yaml-editor-line:", 2_000)
    }

    /**
     * A keystroke in a 5,000-line object costs what it costs in a 400-line one, because the text field
     * holds one block of at most 150 lines either way. CPU time of the same typing, ratio 3 (see [Budget]).
     */
    @Test
    fun aKeystrokeInAFiveThousandLineObjectStaysWithinBudget() = uiTest(expandedDark) {
        // Top-level keys only: no fold around a line fits, so each tap opens the full 150 lines around it.
        fun editorOf(lines: Int) = SectionYamlEditor(flat(lines), onChange = {}).apply { openAt(lines / 2) }
        val small = editorOf(400)
        val large = editorOf(5_000)
        var shown by mutableStateOf(small)
        setContent { Themed(expandedDark) { shown.Content(Modifier.fillMaxSize()) } }
        waitForIdle()

        fun measure(editor: SectionYamlEditor, runs: Int = 2): Duration {
            shown = editor
            waitForIdle()
            val field = onNodeWithTag(EDITOR_SECTION_TAG)
            return Budget.bestOf(runs = runs) { repeat(KEYSTROKES) { field.performTextInput("x") } }
        }
        measure(small, runs = 1)
        val reference = measure(small)
        val elapsed = measure(large)
        assertTrue(large.text.length > small.text.length * 10)
        assertEquals(150, fieldText().lines().size, "the open block is the full 150 lines")
        Budget.assertScalesLikeReference("$KEYSTROKES keystrokes in a 150-line block of 5,000 lines", reference, elapsed, maxRatio = 3.0)
    }

    /** Typing after the dry run drops the diff: the confirmation is only ever of the latest dry run (design 3.2). */
    @Test
    fun typingAfterTheDryRunDropsTheDiff() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        setContent { Themed(compactLight) { live.Screen() } }
        onNodeWithTag(EDITOR_SECTION_TAG).performTextReplacement(fieldText().replace("replicas: 2", "replicas: 3"))
        onNode(hasText("Review changes") and hasClickAction()).performClick()
        assertIs<EditStep.Review>(live.viewModel.state.value.step)
        onNodeWithText("Lines").performClick()
        assertEquals(DiffView.UNIFIED, live.viewModel.state.value.diffView)
        onNodeWithText("Back to editing").performClick()
        onNodeWithTag(EDITOR_SECTION_TAG).performTextReplacement(fieldText().replace("replicas: 3", "replicas: 4"))
        waitForIdle()
        assertIs<EditStep.Editing>(live.viewModel.state.value.step)
        assertTrue(live.viewModel.state.value.dirty)
    }

    private companion object {
        const val KEYSTROKES = 20

        fun flat(lines: Int): String = (0 until lines).joinToString("\n", postfix = "\n") { "key-$it: value $it" }
    }
}
