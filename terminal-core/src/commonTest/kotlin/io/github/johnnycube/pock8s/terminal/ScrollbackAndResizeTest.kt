package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScrollbackAndResizeTest {
    @Test
    fun `lines leaving the top go to a bounded scrollback the oldest dropped first`() {
        val terminal = Terminal(20, 5, scrollbackLines = 100)
        for (line in 1..1_000) terminal.write("line $line\r\n")
        assertEquals(100, terminal.scrollbackSize)
        assertEquals("line 897", terminal.line(-100).toText())
        assertEquals("line 996", terminal.line(-1).toText())
        assertEquals("line 997", terminal.line(0).toText())
        assertEquals("line 1000", terminal.line(3).toText())
        assertFailsWith<IllegalArgumentException> { terminal.line(-101) }
        terminal.checkInvariants(scrollbackCapacity = 100)
    }

    @Test
    fun `the default scrollback is 5000 lines`() {
        val terminal = Terminal(20, 24)
        repeat(6_000) { terminal.write("x\r\n") }
        assertEquals(5_000, terminal.scrollbackSize)
    }

    @Test
    fun `a full scrollback reuses its dropped lines instead of making new ones`() {
        val terminal = Terminal(20, 3, scrollbackLines = 4)
        repeat(10) { terminal.write("fill\r\n") }
        val oldest = terminal.line(-4)
        terminal.write("next\r\n")
        assertSame(oldest, terminal.line(2), "the dropped line came back as the new bottom line")
        assertEquals("", terminal.line(2).toText())
    }

    /** A reader of the output finds out by it which lines are new. */
    @Test
    fun `the count of lines scrolled off goes on when the scrollback is full`() {
        val terminal = Terminal(20, 5, scrollbackLines = 100)
        for (line in 1..1_000) terminal.write("line $line\r\n")
        assertEquals(100, terminal.scrollbackSize)
        assertEquals(996, terminal.scrolledOffLines)
        terminal.write("${CSI}3J")
        assertEquals(996, terminal.scrolledOffLines, "erased, and gone all the same")
        terminal.write("$CSI?1049h" + "x\r\n".repeat(20))
        assertEquals(996, terminal.scrolledOffLines, "the alternate screen keeps no lines")
    }

    @Test
    fun `without scrollback nothing is kept`() {
        val terminal = Terminal(20, 3, scrollbackLines = 0)
        repeat(10) { terminal.write("x\r\n") }
        assertEquals(0, terminal.scrollbackSize)
        assertEquals(8, terminal.scrolledOffLines)
    }

    @Test
    fun `erase saved lines empties the scrollback`() {
        val terminal = Terminal(20, 3)
        repeat(10) { terminal.write("x\r\n") }
        terminal.write("${CSI}3J")
        assertEquals(0, terminal.scrollbackSize)
    }

    @Test
    fun `sizes and scrollback are bounded`() {
        assertFailsWith<IllegalArgumentException> { Terminal(0, 24) }
        assertFailsWith<IllegalArgumentException> { Terminal(80, TerminalLimits.MAX_ROWS + 1) }
        assertFailsWith<IllegalArgumentException> { Terminal(TerminalLimits.MAX_COLUMNS + 1, 24) }
        assertFailsWith<IllegalArgumentException> { Terminal(80, 24, scrollbackLines = TerminalLimits.MAX_SCROLLBACK + 1) }
        assertFailsWith<IllegalArgumentException> { Terminal(80, 24).resize(80, 0) }
    }

    @Test
    fun `a narrower screen rewraps long lines and keeps the cursor after the text`() {
        val terminal = Terminal(20, 5)
        terminal.write("0123456789abcdefghij" + "KLM\r\n" + "short\r\n" + "$ ")
        terminal.resize(10, 5)
        terminal.assertScreen(
            """
            |0123456789
            |abcdefghij
            |KLM
            |short
            |$
            """,
        )
        assertEquals(4 to 2, terminal.cursorRow to terminal.cursorColumn)
        assertTrue(terminal.line(0).isWrapped)
        assertTrue(terminal.line(1).isWrapped)
        assertFalse(terminal.line(2).isWrapped)
        terminal.checkInvariants()
    }

    @Test
    fun `a wider screen joins what was wrapped and the scrollback comes back`() {
        val terminal = Terminal(10, 3)
        terminal.write("0123456789abcdefghij\r\nsecond\r\nthird\r\n$ ")
        assertEquals(2, terminal.scrollbackSize)
        terminal.resize(30, 4)
        terminal.assertScreen(
            """
            |0123456789abcdefghij
            |second
            |third
            |$
            """,
        )
        assertEquals(0, terminal.scrollbackSize)
        assertEquals(3 to 2, terminal.cursorRow to terminal.cursorColumn)
        terminal.checkInvariants()
    }

    @Test
    fun `a shorter screen moves the top lines into the scrollback and keeps the cursor line`() {
        val terminal = Terminal(20, 6)
        terminal.write("a\r\nb\r\nc\r\nd\r\n$ ")
        terminal.resize(20, 3)
        terminal.assertScreen(
            """
            |c
            |d
            |$
            """,
        )
        assertEquals(listOf("a", "b"), listOf(terminal.line(-2).toText(), terminal.line(-1).toText()))
        assertEquals(2 to 2, terminal.cursorRow to terminal.cursorColumn)
    }

    @Test
    fun `a pending wrap survives a resize so the next character does not overwrite the last one`() {
        val terminal = Terminal(5, 3)
        terminal.write("abcde")
        terminal.resize(5, 4)
        terminal.write("f")
        assertEquals("abcde", terminal.line(0).toText())
        assertEquals("f", terminal.line(1).toText())
    }

    @Test
    fun `reflow moves a wide character that no longer fits to the next line`() {
        val terminal = Terminal(6, 3)
        terminal.write("abc漢x")
        terminal.resize(4, 3)
        terminal.assertScreen(
            """
            |abc
            |漢x
            """,
        )
        terminal.resize(6, 3)
        assertEquals("abc漢x", terminal.line(0).toText(), "the pad cell is not output and goes away again")
        terminal.checkInvariants()
    }

    @Test
    fun `the alternate screen is cut not reflowed and the main screen reflows behind it`() {
        val terminal = Terminal(10, 3)
        terminal.write("0123456789abc\r\n$ " + decset(1049) + cup(1, 1) + "ALT-SCREEN" + cup(3, 10))
        terminal.resize(5, 3)
        assertEquals("ALT-S", terminal.line(0).toText())
        assertEquals(2 to 4, terminal.cursorRow to terminal.cursorColumn)
        terminal.write(decrst(1049))
        terminal.assertScreen(
            """
            |56789
            |abc
            |$
            """,
        )
        assertEquals(2 to 2, terminal.cursorRow to terminal.cursorColumn)
        terminal.checkInvariants()
    }

    @Test
    fun `resize resets the margins and extends the tab stops`() {
        val terminal = Terminal(10, 5)
        terminal.write(decstbm(2, 3))
        terminal.resize(20, 6)
        terminal.write(cup(6, 1) + "\r\n")
        assertEquals(1, terminal.scrollbackSize, "the full screen scrolls again")
        terminal.write(cup(1, 1) + "\t\tx")
        assertEquals('x'.code, terminal.line(0).codePoint(16))
    }
}
