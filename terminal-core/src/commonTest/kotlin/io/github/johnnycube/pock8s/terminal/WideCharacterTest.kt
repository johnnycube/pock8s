package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WideCharacterTest {
    @Test
    fun `the width table knows ASCII CJK emoji and combining marks`() {
        assertEquals(1, UnicodeWidth.of('a'.code))
        assertEquals(1, UnicodeWidth.of('é'.code))
        assertEquals(2, UnicodeWidth.of('漢'.code))
        assertEquals(2, UnicodeWidth.of('ア'.code))
        assertEquals(2, UnicodeWidth.of(0xFF21), "full-width A")
        assertEquals(1, UnicodeWidth.of(0xFF71), "half-width katakana")
        assertEquals(2, UnicodeWidth.of(0x1F600), "grinning face")
        assertEquals(2, UnicodeWidth.of(0x1F680), "rocket")
        assertEquals(1, UnicodeWidth.of(0x2764), "heart without emoji presentation")
        assertEquals(0, UnicodeWidth.of(0x0301), "combining acute")
        assertEquals(0, UnicodeWidth.of(0x200D), "zero width joiner")
        assertEquals(0, UnicodeWidth.of(0xFE0F), "variation selector 16")
        assertEquals(0, UnicodeWidth.of(0x1160), "Hangul medial vowel")
        assertEquals(2, UnicodeWidth.of(0xAC00), "Hangul syllable")
        assertEquals(1, UnicodeWidth.of(0x00AD), "soft hyphen")
        assertEquals(1, UnicodeWidth.of(0xE000), "private use")
    }

    @Test
    fun `a wide character takes two cells and moves the cursor two`() {
        val terminal = Terminal(10, 2)
        terminal.write("a漢b")
        val line = terminal.line(0)
        assertEquals('漢'.code, line.codePoint(1))
        assertTrue(line.style(1).isWide)
        assertTrue(line.style(2).isWideContinuation)
        assertEquals('b'.code, line.codePoint(3))
        assertEquals("", line.text(2))
        assertEquals("a漢b", line.toText())
        assertEquals(4, terminal.cursorColumn)
    }

    @Test
    fun `emoji from the supplementary planes arrive as one character`() {
        val terminal = Terminal(10, 2)
        terminal.write("🚀!")
        assertEquals(0x1F680, terminal.line(0).codePoint(0))
        assertEquals("🚀", terminal.line(0).text(0))
        assertEquals("🚀!", terminal.line(0).toText())
    }

    @Test
    fun `a wide character that does not fit in the last column wraps whole`() {
        val terminal = Terminal(5, 3)
        terminal.write("abcd漢")
        terminal.assertScreen(
            """
            |abcd
            |漢
            """,
        )
        assertTrue(terminal.line(0).isWrapped)
        assertEquals(2, terminal.cursorColumn)
        terminal.checkInvariants()
    }

    @Test
    fun `without autowrap a wide character at the margin goes one column back`() {
        val terminal = Terminal(5, 3)
        terminal.write(decrst(7) + "abcd漢")
        assertEquals("abc漢", terminal.line(0).toText())
        terminal.checkInvariants()
    }

    @Test
    fun `overwriting either half of a wide character blanks the other half`() {
        val terminal = Terminal(10, 2)
        terminal.write("漢字" + cup(1, 2) + "x")
        assertEquals(" x字", terminal.line(0).toText())
        terminal.write(cup(1, 3) + "y")
        assertEquals(" xy", terminal.line(0).toText().trimEnd())
        terminal.checkInvariants()
    }

    @Test
    fun `erasing inserting and deleting through a wide character leave no half behind`() {
        val terminal = Terminal(6, 4)
        terminal.write("a漢bc" + cup(1, 3) + "${CSI}1X")
        assertEquals("a  bc", terminal.line(0).toText())

        terminal.write(cup(2, 1) + "a漢bc" + cup(2, 3) + "${CSI}1P")
        assertEquals("a bc", terminal.line(1).toText())

        terminal.write(cup(3, 1) + "abcd漢" + cup(3, 1) + "${CSI}1@")
        assertEquals(" abcd", terminal.line(2).toText(), "the wide character pushed over the margin is gone whole")
        terminal.checkInvariants()
    }

    @Test
    fun `combining marks join the character before them`() {
        val terminal = Terminal(10, 2)
        terminal.write("éx")
        val line = terminal.line(0)
        assertEquals('e'.code, line.codePoint(0))
        assertContentEquals(intArrayOf(0x0301), line.combiningMarks(0))
        assertEquals("é", line.text(0))
        assertEquals('x'.code, line.codePoint(1))
        assertEquals(2, terminal.cursorColumn)
    }

    @Test
    fun `a combining mark after a wide character joins its first cell`() {
        val terminal = Terminal(10, 2)
        terminal.write("漢́")
        assertContentEquals(intArrayOf(0x0301), terminal.line(0).combiningMarks(0))
        assertNull(terminal.line(0).combiningMarks(1))
    }

    @Test
    fun `a combining mark in the last column joins it while the wrap is pending`() {
        val terminal = Terminal(3, 2)
        terminal.write("abc̈")
        assertEquals("c̈", terminal.line(0).text(2))
        assertEquals(0, terminal.cursorRow)
    }

    @Test
    fun `a combining mark at the start of a line has nothing to join and is dropped`() {
        val terminal = Terminal(10, 2)
        terminal.write("́a")
        assertEquals("a", terminal.line(0).toText())
    }

    @Test
    fun `combining marks per cell are bounded`() {
        val terminal = Terminal(10, 2)
        terminal.write("Z" + "̶".repeat(1_000))
        assertEquals(TerminalLimits.MAX_COMBINING_MARKS, terminal.line(0).combiningMarks(0)!!.size)
    }

    @Test
    fun `a zero width joiner sequence shows as its parts`() {
        val terminal = Terminal(10, 2)
        terminal.write("👩‍💻")
        val line = terminal.line(0)
        assertEquals(0x1F469, line.codePoint(0))
        assertContentEquals(intArrayOf(0x200D), line.combiningMarks(0))
        assertEquals(0x1F4BB, line.codePoint(2))
        assertEquals(4, terminal.cursorColumn)
    }

    @Test
    fun `a wide character does not fit a one-column terminal and is dropped`() {
        val terminal = Terminal(1, 2)
        terminal.write("漢a")
        assertEquals("a", terminal.line(0).toText())
        terminal.checkInvariants()
    }
}
