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
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import io.github.johnnycube.pock8s.domain.model.SecretTexts
import io.github.johnnycube.pock8s.feature.detail.Budget
import io.github.johnnycube.pock8s.feature.detail.assertComposesOnScreenOnly
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.expandedDark
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.EditorLimits
import io.github.johnnycube.pock8s.feature.detail.yaml.InsertionGuard
import io.github.johnnycube.pock8s.feature.detail.yaml.MaskedTokens
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.feature.detail.yaml.editorLineTag
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    /**
     * A6 review, item 5: an insertion of more than one character that the screen's guard holds never becomes the field's
     * text nor its undo; the screen gets it after the edit. One typed character is the field's.
     */
    @Test
    fun anInsertionTheGuardHoldsNeverBecomesTheFieldsText() = uiTest(compactLight) {
        val start = "kind: ConfigMap\n"
        val editor = SectionYamlEditor(start, onChange = {})
        val taken = mutableListOf<Pair<String, String>>()
        editor.insertions = object : InsertionGuard {
            override fun holds(after: CharSequence): Boolean = SecretTexts.mayHold(after)

            override fun take(before: String, after: String) {
                taken += before to after
            }
        }
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val field = onNodeWithTag(EDITOR_SECTION_TAG)
        val value = "c2VjcmV0LXZhbHVlLXBhc3RlZA=="
        field.performTextReplacement("kind: Secret\ndata:\n  password: $value")
        waitForIdle()
        assertEquals(start, editor.text)
        assertFalse(editor.canUndo, "nothing of the paste in the undo")
        val (before, after) = taken.single()
        assertEquals(start, before)
        assertTrue(value in after)
        // One character typed is the field's; so is a paste into a text that cannot hold a Secret.
        field.performTextReplacement(fieldText() + "x")
        waitForIdle()
        assertTrue(editor.text.startsWith("kind: ConfigMapx"))
        field.performTextReplacement(fieldText() + "\nlabels: {}")
        waitForIdle()
        assertTrue("labels: {}" in editor.text)
        assertEquals(1, taken.size)
    }

    private fun DesktopComposeUiTest.selection(): TextRange? =
        onNodeWithTag(EDITOR_SECTION_TAG).fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.TextSelectionRange) { null }

    private fun DesktopComposeUiTest.focused(): Boolean =
        onNodeWithTag(EDITOR_SECTION_TAG).fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.Focused) { null } == true

    /** The reviewer's Deployment, which names a Secret, with a Secret after it, so the guard holds every insertion. */
    private val deployment =
        "apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: web\nspec:\n  template:\n    spec:\n      containers:\n" +
            "      - name: web\n        image: nginx\n        env:\n        - name: PW\n          valueFrom:\n" +
            "            secretKeyRef: {name: db, key: password}\n" +
            "---\napiVersion: v1\nkind: Secret\nmetadata:\n  name: db\n"

    /** A guard that holds what may hold a Secret and puts what it held back in as the screen does, counting each. */
    private class Taking(private val editor: SectionYamlEditor) : InsertionGuard {
        var taken = 0

        override fun holds(after: CharSequence): Boolean = SecretTexts.mayHold(after)

        override fun take(before: String, after: String) {
            taken++
            editor.change(after)
        }
    }

    /**
     * A6 re-review, item 1: after a held insertion the screen put back, the cursor stands at the end of the insertion and
     * the block stays open with the focus, in a document edited whole (the reviewer's probe: cursor 143, five characters
     * inserted, the cursor then at 148, not at the end of the block) and in one block of a larger document. The next
     * character goes where the user typed.
     */
    @Test
    fun aHeldInsertionLeavesTheCursorAtItsEndAndTheBlockOpen() = uiTest(compactLight) {
        val editor = SectionYamlEditor(deployment, onChange = {})
        val guard = Taking(editor)
        editor.insertions = guard
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val field = onNodeWithTag(EDITOR_SECTION_TAG)
        field.performClick()
        val at = deployment.indexOf("nginx") + "nginx".length
        assertEquals(143, at)
        field.performTextInputSelection(TextRange(at))
        waitForIdle()
        field.performTextInput(":1.27")
        waitForIdle()
        assertEquals(1, guard.taken, "held and put back")
        assertEquals(TextRange(148), selection())
        assertTrue(focused(), "the block keeps the focus")
        field.performTextInput("x")
        waitForIdle()
        assertTrue("image: nginx:1.27x\n" in editor.text)
        assertEquals(TextRange(149), selection())
    }

    @Test
    fun aHeldInsertionInOneBlockOfALargerDocumentKeepsThatBlockOpen() = uiTest(compactLight) {
        val editor = SectionYamlEditor(deployment, onChange = {}, limits = EditorLimits(sectionLines = 12, sectionChars = 400))
        val guard = Taking(editor)
        editor.insertions = guard
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val line = deployment.lines().indexOfFirst { "nginx" in it }
        onNodeWithTag(editorLineTag(line)).performClick()
        waitForIdle()
        val block = editor.openText()!!
        assertTrue(block.length < deployment.length, "one block, not the whole document")
        val field = onNodeWithTag(EDITOR_SECTION_TAG)
        val at = block.indexOf("nginx") + "nginx".length
        field.performTextInputSelection(TextRange(at))
        waitForIdle()
        field.performTextInput(":1.27")
        waitForIdle()
        assertEquals(1, guard.taken)
        assertTrue(editor.openText()!!.contains("nginx:1.27"), "the block with the insertion is open")
        assertEquals(TextRange(at + 5), selection())
        assertTrue(focused())
        field.performTextInput("x")
        waitForIdle()
        assertTrue("image: nginx:1.27x\n" in editor.text)
    }

    /** A6 re-review, item 5: a character typed over a selection of more than one character is held like a paste. */
    @Test
    fun aTextPutInPlaceOfASelectionIsHeldHoweverShort() = uiTest(compactLight) {
        val editor = SectionYamlEditor(deployment, onChange = {})
        val guard = Taking(editor)
        editor.insertions = guard
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val field = onNodeWithTag(EDITOR_SECTION_TAG)
        field.performClick()
        val start = deployment.indexOf("nginx")
        field.performTextInputSelection(TextRange(start, start + 5))
        waitForIdle()
        field.performTextInput("h")
        waitForIdle()
        assertEquals(1, guard.taken, "held, though it differs by one character")
        assertTrue("image: h\n" in editor.text)
        assertEquals(TextRange(start + 1), selection())
        // One character typed without a selection is the field's own.
        field.performTextInput("t")
        waitForIdle()
        assertEquals(1, guard.taken)
        assertTrue("image: ht\n" in editor.text)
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
