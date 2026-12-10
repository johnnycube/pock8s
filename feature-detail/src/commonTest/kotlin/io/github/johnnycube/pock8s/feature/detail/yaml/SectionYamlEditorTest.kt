package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The section editor's document model without a screen: which block a tap opens, how a closed block becomes the
 * document, and undo across blocks. The keystroke budget and the screen are in its desktop tests.
 */
class SectionYamlEditorTest {
    private var changes = 0
    private val limits = EditorLimits(sectionLines = 6, sectionChars = 400)

    private fun large(): String = buildString {
        appendLine("apiVersion: v1")
        appendLine("kind: ConfigMap")
        appendLine("metadata:")
        appendLine("  name: big")
        appendLine("data:")
        for (index in 0 until 10) appendLine("  key$index: value$index")
        appendLine("spec:")
        appendLine("  small:")
        appendLine("    a: 1")
        appendLine("    b: 2")
    }

    @Test
    fun aSmallDocumentIsEditedWhole() {
        val editor = SectionYamlEditor("a: 1\nb: 2\n", { changes++ }, limits)
        assertTrue(editor.wholeEditable)
        assertEquals("a: 1\nb: 2\n", editor.text)
    }

    @Test
    fun aTapOpensTheLargestFoldThatFits() {
        val editor = SectionYamlEditor(large(), { changes++ }, limits)
        assertFalse(editor.wholeEditable)
        // metadata: 2 lines, fits; its parent is the document.
        editor.openAt(3)
        assertEquals("metadata:\n  name: big", editor.openText())
        // spec.small.a: the fold `spec` (4 lines) fits.
        editor.openAt(17)
        assertEquals("spec:\n  small:\n    a: 1\n    b: 2", editor.openText())
    }

    @Test
    fun aFoldTooLargeOpensTheLinesAroundTheTap() {
        val editor = SectionYamlEditor(large(), { changes++ }, limits)
        editor.openAt(10)
        val open = editor.openText()!!.lines()
        assertEquals(limits.sectionLines, open.size)
        assertTrue("  key5: value5" in open)
    }

    @Test
    fun aClosedBlockBecomesTheDocumentAndUndoesAsOneStep() {
        val text = large()
        val editor = SectionYamlEditor(text, { changes++ }, limits)
        editor.openAt(3)
        editor.type("metadata:\n  name: bigger")
        assertEquals(text.replace("name: big", "name: bigger"), editor.text, "the open block is part of the text")
        editor.commit()
        assertNull(editor.openText())
        assertEquals(text.replace("name: big", "name: bigger"), editor.text)
        assertTrue(editor.canUndo)
        editor.undo()
        assertEquals(text, editor.text)
        assertTrue(editor.canRedo)
        editor.redo()
        assertEquals(text.replace("name: big", "name: bigger"), editor.text)
        assertEquals(3, changes, "the closed block, the undo and the redo")
    }

    @Test
    fun replacingTheTextForgetsTheHistoryAndTheMarks() {
        val editor = SectionYamlEditor(large(), { changes++ }, limits)
        editor.openAt(3)
        editor.type("metadata:\n  name: x")
        editor.commit()
        editor.diagnostics = listOf(YamlDiagnostic(2))
        val before = changes
        editor.replaceText("a: 1\n")
        assertFalse(editor.canUndo)
        assertEquals(emptyList(), editor.diagnostics)
        assertEquals("a: 1\n", editor.text)
        assertEquals(before, changes, "replacing is not the user's change")
    }

    @Test
    fun searchFindsEveryPlaceIgnoringCase() {
        val editor = SectionYamlEditor(large(), { changes++ }, limits)
        assertEquals(listOf(YamlMatch(5, 2, 6), YamlMatch(5, 8, 14)), editor.search("KEY0") + editor.search("value0"))
    }

    @Test
    fun aLineLongerThanABlockStaysReadOnly() {
        val editor = SectionYamlEditor("a: 1\nlong: ${"x".repeat(500)}\n" + "b: 2\n".repeat(10), { changes++ }, limits)
        editor.openAt(1)
        assertEquals(1, editor.tooLong)
        assertNull(editor.openText())
        editor.openAt(3)
        assertNull(editor.tooLong, "another line opens, and the notice goes")
    }

    /** A problem's row opens its line: the block around it, the cursor at the line's start, in the text's lines. */
    @Test
    fun editOpensTheBlockOfALineWithTheCursorOnIt() {
        val editor = SectionYamlEditor(large(), { changes++ }, limits)
        editor.edit(9)
        val field = editor.openField()!!
        val text = field.text.toString()
        val cursor = field.selection.start
        assertEquals("  key4: value4", text.substring(cursor).substringBefore('\n'))
    }

    private fun SectionYamlEditor.type(text: String) {
        openField()!!.setTextAndPlaceCursorAtEnd(text)
    }
}
