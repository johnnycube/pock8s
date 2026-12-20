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

    /**
     * Lines taken out for the user ("Remove the server's fields", M4-8) are one change: the callback runs, the line that
     * now stands where they were is marked, one undo brings them all back without the marks, and redo takes them out.
     */
    @Test
    fun removedLinesAreOneUndoableChangeWithTheirPlacesMarked() {
        val before = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n  uid: x\n  resourceVersion: \"3\"\ndata:\n  k: v\nstatus:\n" +
            "  x: 1\n"
        val after = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\ndata:\n  k: v\n"
        val editor = SectionYamlEditor(before, { changes++ }, limits.copy(sectionLines = 150, sectionChars = 4000))
        editor.diagnostics = listOf(YamlDiagnostic(5))

        editor.removeLines(after, listOf(9..10, 5..6))

        assertEquals(after, editor.text)
        assertEquals(1, changes, "a change the user asked for")
        // `status` went from the end: the mark is on the last line drawn, not on the empty one after the final newline.
        assertEquals(setOf(4, 5), editor.removedMarks, "where `data:` now stands, and the last line drawn")
        assertEquals(emptyList(), editor.diagnostics, "the old lines' problems went with them")
        assertTrue(editor.canUndo)

        editor.undo()
        assertEquals(before, editor.text)
        assertEquals(emptySet(), editor.removedMarks)
        assertEquals(2, changes)
        assertFalse(editor.canUndo, "one step")

        editor.redo()
        assertEquals(after, editor.text)
        assertEquals(3, changes)
    }

    /** In a document larger than one block the change closes the open block first, so the block's edit is a step of its own. */
    @Test
    fun removedLinesAfterATypedChangeUndoInTwoSteps() {
        val editor = SectionYamlEditor(large(), { changes++ }, limits)
        editor.openAt(3)
        editor.openField()!!.setTextAndPlaceCursorAtEnd("metadata:\n  name: small")
        val typed = editor.text
        val shorter = typed.replace("spec:\n  small:\n    a: 1\n    b: 2\n", "")

        editor.removeLines(shorter, listOf(16..19))

        assertEquals(shorter, editor.text)
        editor.undo()
        assertEquals(typed, editor.text)
        editor.undo()
        assertEquals(large(), editor.text)
    }

    /** The next change the user types takes the marks away: they belong to the text right after the removal. */
    @Test
    fun theMarksLastUntilTheNextChange() {
        val editor = SectionYamlEditor("a: 1\nb: 2\nc: 3\n", { changes++ }, limits)
        editor.removeLines("a: 1\nc: 3\n", listOf(2..2))
        assertEquals(setOf(1), editor.removedMarks)
        editor.openField()!!.setTextAndPlaceCursorAtEnd("a: 1\nc: 4")
        editor.commit()
        assertEquals(emptySet(), editor.removedMarks)
    }

    /** "Start empty" (M4-8): an empty document is one open block the user types into, and the change is reported. */
    @Test
    fun anEmptyDocumentIsTypedInto() {
        val editor = SectionYamlEditor("", { changes++ }, limits)
        assertTrue(editor.wholeEditable)
        assertEquals("", editor.openText())
        editor.openField()!!.setTextAndPlaceCursorAtEnd("apiVersion: v1\nkind: ConfigMap")
        editor.commit()
        assertEquals("apiVersion: v1\nkind: ConfigMap", editor.text)
        assertEquals(1, changes)
        editor.undo()
        assertEquals("", editor.text)
    }

    /** A text without a final newline has no empty line after it: a removal at its end marks its last line too. */
    @Test
    fun aRemovalAtTheEndMarksTheLastLineDrawn() {
        val editor = SectionYamlEditor("a: 1\nb: 2\nc: 3", { changes++ }, limits)
        editor.removeLines("a: 1\nb: 2", listOf(3..3))
        assertEquals(setOf(1), editor.removedMarks)
        val trailing = SectionYamlEditor("a: 1\nb: 2\nc: 3\n", { changes++ }, limits)
        trailing.removeLines("a: 1\n", listOf(2..3))
        assertEquals(setOf(0), trailing.removedMarks)
    }
}
