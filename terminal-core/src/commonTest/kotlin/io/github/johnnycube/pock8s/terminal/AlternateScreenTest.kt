package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The alternate screen, which `vi` and `less` need (vttest, menu 11 "xterm features", alternate screen). The
 * transcripts are trimmed recordings of what vim and less write with TERM=xterm-256color.
 */
class AlternateScreenTest {
    private val shellSession = tty("$ cat notes.txt\nhello\nworld\n$ vi notes.txt\n")

    private val vimStart = "$CSI?1049h${CSI}22;0;0t$CSI?1h$ESC=$CSI?2004h${CSI}1;10r$CSI?12h$CSI?12l" +
        "${CSI}22;2t${CSI}22;1t${CSI}27m${CSI}23m${CSI}29m${CSI}m${CSI}H${CSI}2J$CSI?25l" +
        "${CSI}10;1H\"notes.txt\" 2L, 12B${CSI}1;1Hhello\r\nworld\r\n" +
        "${CSI}94m~${CSI}m\r\n${CSI}94m~${CSI}m\r\n${CSI}94m~${CSI}m\r\n${CSI}94m~${CSI}m\r\n" +
        "${CSI}94m~${CSI}m\r\n${CSI}94m~${CSI}m\r\n${CSI}94m~${CSI}m\r\n" +
        "${CSI}1;1H$CSI?25h"

    private val vimQuit = "$CSI?25l${CSI}10;1H${CSI}K${CSI}10;1H:q\r$CSI?2004l$CSI?1l$ESC>$CSI?25h$CSI?1049l${CSI}23;0;0t"

    @Test
    fun `vi draws on the alternate screen and the shell comes back unchanged`() {
        val terminal = Terminal(40, 10)
        terminal.write(shellSession)
        val shellScreen = terminal.screenText()
        val shellCursor = terminal.cursorRow to terminal.cursorColumn

        terminal.write(vimStart)
        assertTrue(terminal.isAlternateScreen)
        assertTrue(terminal.inputModes.applicationCursorKeys)
        assertTrue(terminal.inputModes.bracketedPaste)
        assertTrue(terminal.inputModes.applicationKeypad)
        assertTrue(terminal.isCursorVisible)
        terminal.assertScreen(
            """
            |hello
            |world
            |~
            |~
            |~
            |~
            |~
            |~
            |~
            |"notes.txt" 2L, 12B
            """,
        )
        assertEquals(TerminalColor.indexed(12), terminal.line(2).style(0).foreground)
        assertEquals(0 to 0, terminal.cursorRow to terminal.cursorColumn)
        assertEquals(0, terminal.scrollbackSize, "the alternate screen has no scrollback")
        assertEquals("\u001bOA", KeyEncoder.encode(TerminalKey.Up, modes = terminal.inputModes).decodeToString())

        terminal.write(vimQuit)
        assertFalse(terminal.isAlternateScreen)
        assertEquals(shellScreen, terminal.screenText())
        assertEquals(shellCursor, terminal.cursorRow to terminal.cursorColumn)
        assertEquals(InputModes(), terminal.inputModes)
        assertEquals("\u001b[A", KeyEncoder.encode(TerminalKey.Up, modes = terminal.inputModes).decodeToString())
        terminal.checkInvariants()
    }

    @Test
    fun `scrolling in vi does not reach the shell's scrollback`() {
        val terminal = Terminal(40, 10)
        terminal.write(shellSession)
        val scrollback = terminal.scrollbackSize
        terminal.write(vimStart)
        repeat(100) { terminal.write("${CSI}10;1Hline $it\r\n") }
        terminal.write(vimQuit)
        assertEquals(scrollback, terminal.scrollbackSize)
    }

    @Test
    fun `less pages on the alternate screen with application cursor keys`() {
        val terminal = Terminal(30, 6)
        terminal.write(tty("$ less big.log\n"))
        terminal.write("$CSI?1049h${CSI}22;0;0t$CSI?1h$ESC=\r")
        terminal.write("line 1\r\nline 2\r\nline 3\r\nline 4\r\nline 5\r\n${CSI}7mbig.log${CSI}27m${CSI}K")
        terminal.assertScreen(
            """
            |line 1
            |line 2
            |line 3
            |line 4
            |line 5
            |big.log
            """,
        )
        assertTrue(terminal.line(5).style(0).isInverse)
        assertEquals("\u001bOB", KeyEncoder.encode(TerminalKey.Down, modes = terminal.inputModes).decodeToString())
        // One line down: less scrolls the whole screen and redraws the prompt.
        terminal.write("\r${CSI}Kline 6\r\n${CSI}7m:${CSI}27m${CSI}K")
        assertEquals("line 2", terminal.line(0).toText())
        assertEquals("line 6", terminal.line(4).toText())
        terminal.write("\r${CSI}K$CSI?1l$ESC>$CSI?1049l${CSI}23;0;0t")
        terminal.assertScreen(
            """
            |$ less big.log
            """,
        )
        assertEquals(1 to 0, terminal.cursorRow to terminal.cursorColumn)
    }

    @Test
    fun `mode 47 switches without clearing while 1047 clears when it leaves and 1049 when it enters`() {
        val terminal = Terminal(20, 3)
        terminal.write("main")
        terminal.write(decset(47) + cup(1, 1) + "alt" + decrst(47))
        assertEquals("main", terminal.line(0).toText())
        terminal.write(decset(47))
        assertEquals("alt", terminal.line(0).toText(), "47 keeps the alternate screen's content")
        terminal.write(decrst(47) + decset(1047))
        assertEquals("alt", terminal.line(0).toText())
        terminal.write(decrst(1047) + decset(47))
        assertEquals("", terminal.line(0).toText(), "1047 cleared it when it left")
        terminal.write(cup(1, 1) + "again" + decrst(47) + decset(1049))
        assertEquals("", terminal.line(0).toText(), "1049 clears when it enters")
    }

    @Test
    fun `the alternate screen keeps its own saved cursor`() {
        val terminal = Terminal(20, 5)
        terminal.write(cup(2, 3) + "${ESC}7" + decset(1049) + cup(4, 4) + "${ESC}7" + cup(1, 1) + "${ESC}8")
        assertEquals(3 to 3, terminal.cursorRow to terminal.cursorColumn)
        terminal.write(decrst(1049))
        assertEquals(1 to 2, terminal.cursorRow to terminal.cursorColumn)
    }
}
