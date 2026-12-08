package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** vttest, menu 2 "Test of screen features": wrap around, tabs, scroll regions, origin mode, renditions, DECSC. */
class VttestScreenFeaturesTest {
    @Test
    fun `wrap around fills lines with autowrap and overwrites the last column without`() {
        val terminal = Terminal(80, 24)
        terminal.write(cup(1, 1) + decset(7) + "*".repeat(80 * 3))
        terminal.write(decrst(7) + cup(4, 1) + "*".repeat(80 * 3) + decset(7))
        terminal.write(cup(6, 1) + tty("This should be four identical lines of *'s completely filling\n"))
        terminal.write(tty("the top of the screen without any empty lines between.\n(Test of WRAP AROUND mode setting.)"))

        val stars = "*".repeat(80)
        terminal.assertScreen(
            """
            |$stars
            |$stars
            |$stars
            |$stars
            |
            |This should be four identical lines of *'s completely filling
            |the top of the screen without any empty lines between.
            |(Test of WRAP AROUND mode setting.)
            """,
        )
        assertTrue(terminal.line(0).isWrapped)
        assertTrue(terminal.line(1).isWrapped)
        assertFalse(terminal.line(3).isWrapped, "no wrap while autowrap is off")
    }

    @Test
    fun `tab stops are set with HTS cleared with TBC and followed by HT CHT and CBT`() {
        val terminal = Terminal(80, 24)
        val out = StringBuilder(ed(2) + "${CSI}3g" + cup(1, 1))
        for (column in 1..80 step 3) out.append("${ESC}H").append(cuf(3))
        out.append(cup(1, 4))
        for (column in 4..80 step 6) out.append("${CSI}0g").append(cuf(6))
        out.append(cup(1, 7)).append("${CSI}1g${CSI}2g")
        out.append(cup(1, 1))
        for (column in 1..73 step 6) out.append("\t*")
        out.append(cup(2, 2))
        for (column in 2..74 step 6) out.append("     *")
        out.append(cup(4, 1)).append(tty("Test of TAB setting/resetting. These two lines\nshould look the same."))
        terminal.write(out.toString())

        val row = "      *     *     *     *     *     *     *     *     *     *     *     *     *"
        terminal.assertScreen(
            """
            |$row
            |$row
            |
            |Test of TAB setting/resetting. These two lines
            |should look the same.
            """,
        )

        terminal.write(cup(6, 1) + "${CSI}2I" + "x" + "${CSI}2Z" + "y")
        assertEquals("      y     x", terminal.line(5).toText())
    }

    @Test
    fun `the default tab stops are every eight columns and a tab never passes the right margin`() {
        val terminal = Terminal(20, 2)
        terminal.write("a\tb\tc\td")
        terminal.assertScreen(
            """
            |a       b       c  d
            """,
        )
    }

    @Test
    fun `a scroll region scrolls only its own lines up with LF and down with RI`() {
        val terminal = Terminal(40, 24)
        terminal.write(ed(2) + cup(1, 1) + "top line" + cup(24, 1) + "bottom line")
        terminal.write(decstbm(12, 13) + cup(12, 1))
        for (line in 1..30) terminal.write(tty("Soft scroll up region [12..13] Line $line\n"))
        terminal.write(cup(12, 1) + RI + "reverse index")

        assertEquals("top line", terminal.line(0).toText())
        assertEquals("reverse index", terminal.line(11).toText())
        assertEquals("Soft scroll up region [12..13] Line 30", terminal.line(12).toText())
        assertEquals("bottom line", terminal.line(23).toText())
        assertEquals(0, terminal.scrollbackSize, "a region below the top keeps nothing in the scrollback")
        terminal.checkInvariants()
    }

    @Test
    fun `origin mode makes positions relative to the region and keeps the cursor in it`() {
        val host = RecordingHost()
        val terminal = Terminal(80, 24, host = host)
        terminal.write(ed(2) + decstbm(23, 24) + decset(6))
        terminal.write(cup(1, 1) + "Origin mode test. This line should be at the bottom of the screen.")
        terminal.write(cup(1, 1) + RI)
        assertEquals(22, terminal.cursorRow, "RI at the top margin scrolls the region down, the cursor stays")
        terminal.write(cup(1, 1) + "This line should be the one above the bottom of the screen.")
        terminal.write(cup(9, 1) + "${CSI}6n")
        assertEquals(listOf("${CSI}2;1R"), host.replies, "the report is relative to the region")
        terminal.write(decrst(6) + decstbm(0, 0) + cup(1, 1) + "Origin mode test. This line should be at the top of the screen.")

        assertEquals("Origin mode test. This line should be at the top of the screen.", terminal.line(0).toText())
        assertEquals("This line should be the one above the bottom of the screen.", terminal.line(22).toText())
        assertEquals("Origin mode test. This line should be at the bottom of the screen.", terminal.line(23).toText())
    }

    @Test
    fun `graphic renditions are kept per cell`() {
        val terminal = Terminal(80, 24)
        terminal.write("${CSI}0m" + "n" + "${CSI}1m" + "b" + "${CSI}0;4m" + "u" + "${CSI}0;5m" + "k" + "${CSI}0;7m" + "i")
        terminal.write("${CSI}0;1;4;5;7m" + "a" + "${CSI}m" + "z")

        val line = terminal.line(0)
        assertEquals(CellStyle.Default, line.style(0))
        assertTrue(line.style(1).isBold)
        assertTrue(line.style(2).isUnderline && !line.style(2).isBold)
        assertTrue(line.style(3).isBlink)
        assertTrue(line.style(4).isInverse)
        line.style(5).let { assertTrue(it.isBold && it.isUnderline && it.isBlink && it.isInverse) }
        assertEquals(CellStyle.Default, line.style(6))
    }

    @Test
    fun `DECSC and DECRC save and restore the place the pen and the character set`() {
        val terminal = Terminal(80, 24)
        terminal.write(cup(5, 10) + "${CSI}1;31m" + "${ESC}(0" + "${ESC}7")
        terminal.write(cup(20, 1) + "${CSI}0m" + "${ESC}(B" + "plain")
        terminal.write("${ESC}8" + "q")

        assertEquals(0x2500, terminal.line(4).codePoint(9), "line drawing set restored")
        assertTrue(terminal.line(4).style(9).isBold)
        assertEquals(TerminalColor.indexed(1), terminal.line(4).style(9).foreground)
        assertEquals("plain", terminal.line(19).toText())
    }

    @Test
    fun `DECRC without a saved cursor goes home with the default pen`() {
        val terminal = Terminal(80, 24)
        terminal.write(cup(5, 5) + "${CSI}1m" + "${ESC}8" + "x")
        assertEquals('x'.code, terminal.line(0).codePoint(0))
        assertEquals(CellStyle.Default, terminal.line(0).style(0))
    }

    @Test
    fun `reverse video of the whole screen is a flag for the renderer`() {
        val terminal = Terminal(80, 24)
        terminal.write(decset(5))
        assertTrue(terminal.isReverseVideo)
        terminal.write(decrst(5))
        assertFalse(terminal.isReverseVideo)
    }
}
