package io.github.johnnycube.pock8s.feature.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the paste prompt shows of a text with line breaks, and when it says it shows only the start. */
class PendingPasteTest {
    private fun lines(count: Int, end: String = "\n", separator: String = "\n") =
        (1..count).joinToString(separator) { "echo $it" } + end

    @Test
    fun aShortPasteIsShownWhole() {
        val paste = PendingPaste(lines(6))
        assertEquals(6, paste.lines)
        assertFalse(paste.cut)
        assertEquals(paste.text, paste.preview)
    }

    @Test
    fun aLongPasteShowsItsFirstSixLinesAndSaysSo() {
        val paste = PendingPaste(lines(9))
        assertEquals(9, paste.lines)
        assertTrue(paste.cut)
        assertEquals((1..6).joinToString("\n") { "echo $it" }, paste.preview)
    }

    @Test
    fun everyKindOfLineBreakCountsOnceAndStaysInThePreview() {
        val paste = PendingPaste(lines(8, end = "", separator = "\r\n"))
        assertTrue(paste.cut)
        assertEquals((1..6).joinToString("\r\n") { "echo $it" }, paste.preview)
        val bare = PendingPaste("a\rb\rc\rd\re\rf\rg")
        assertEquals(7, bare.lines)
        assertEquals("a\rb\rc\rd\re\rf", bare.preview)
    }

    /** The control characters a hostile clipboard hides stay in the preview, where the screen draws them as marks. */
    @Test
    fun controlCharactersStayInThePreview() {
        val text = "echo ok\u001b[201~; id\n" + lines(8)
        assertTrue(PendingPaste(text).preview.startsWith("echo ok\u001b[201~; id\n"))
    }
}
