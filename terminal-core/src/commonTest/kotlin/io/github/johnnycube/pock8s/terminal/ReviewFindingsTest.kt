package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Regression tests for the findings of the independent review of 8 December 2026 (H1, M1 to M3, L1 to L3). */
class ReviewFindingsTest {
    @Test
    fun `H1 a cursor saved on the main screen survives two resizes with the alternate screen between them`() {
        val terminal = Terminal(80, 24)
        terminal.write("${CSI}24;1H${ESC}7")
        terminal.resize(80, 5)
        terminal.write("$CSI?47h")
        terminal.resize(80, 6)
        terminal.write("$CSI?47l${ESC}8")
        terminal.checkInvariants()
        assertTrue(terminal.cursorRow in 0 until 6)
    }

    @Test
    fun `H1 the saved cursor moves with the text it was saved on`() {
        val terminal = Terminal(10, 6)
        terminal.write("one\r\ntwo\r\nthree\r\nfour\r\n${CSI}3;2H${ESC}7${CSI}5;1H")
        terminal.resize(10, 4)
        terminal.write("${ESC}8X")
        assertEquals("tXree", terminal.line(terminal.cursorRow).toText())

        val wide = Terminal(10, 4)
        wide.write("0123456789abc\r\n${CSI}2;3H${ESC}7${CSI}4;1H")
        wide.resize(5, 6)
        wide.write("${ESC}8Y")
        assertEquals("abY", wide.line(wide.cursorRow).toText(), "the saved place follows the reflow")
    }

    @Test
    fun `M1 DECRC in origin mode clamps to the current margins and the report stays positive`() {
        val host = RecordingHost()
        val terminal = Terminal(80, 24, host = host)
        terminal.write("${CSI}5;20r$CSI?6h${ESC}7${CSI}15;20r${ESC}8${CSI}6n$CSI?6n")
        assertEquals(listOf("${CSI}1;1R", "$CSI?1;1R"), host.replies)
        assertEquals(14, terminal.cursorRow)
    }

    @Test
    fun `M2 REP repeats at most to the end of the line`() {
        val terminal = Terminal(10, 3)
        terminal.write("ab${CSI}65535b")
        assertEquals("abbbbbbbbb", terminal.line(0).toText())
        assertEquals(0 to 9, terminal.cursorRow to terminal.cursorColumn)
        terminal.write("${CSI}65535b")
        assertEquals("bbbbbbbbbb", terminal.line(1).toText(), "from a pending wrap: one more line")
        assertEquals("", terminal.line(2).toText())
        terminal.write("\r\n漢${CSI}65535b")
        assertEquals("漢漢漢漢漢", terminal.line(2).toText())
    }

    @Test
    fun `M3 a height change keeps the line objects and their wrapping`() {
        val terminal = Terminal(10, 6)
        terminal.write("0123456789abc\r\nnext\r\n$ ")
        val wrapped = terminal.line(0)
        terminal.resize(10, 2)
        assertEquals(listOf("next", "$"), listOf(terminal.line(0).toText(), terminal.line(1).toText()))
        assertTrue(terminal.line(-2) === wrapped)
        assertTrue(terminal.line(-2).isWrapped)
        terminal.resize(10, 6)
        assertTrue(terminal.line(0) === wrapped, "a taller screen takes the lines back")
        assertEquals(0, terminal.scrollbackSize)
        assertEquals(3 to 2, terminal.cursorRow to terminal.cursorColumn)
        terminal.checkInvariants()
    }

    @Test
    fun `L1 a line keeps at most one combining mark per cell`() {
        val terminal = Terminal(10, 2)
        terminal.write("á̂b́̂ć̂d́̂é̂f́̂")
        val marks = (0 until 10).sumOf { terminal.line(0).combiningMarks(it)?.size ?: 0 }
        assertEquals(10, marks)
        terminal.checkInvariants()
    }

    @Test
    fun `L1 the scrollback holds no more cells than its budget`() {
        val terminal = Terminal(1_000, 5, scrollbackLines = TerminalLimits.MAX_SCROLLBACK)
        repeat(3_000) { terminal.write("x\r\n") }
        assertEquals(TerminalLimits.MAX_SCROLLBACK_CELLS / 1_000, terminal.scrollbackSize)
        terminal.resize(100, 5)
        repeat(30_000) { terminal.write("x\r\n") }
        assertEquals(TerminalLimits.MAX_SCROLLBACK_CELLS / 100, terminal.scrollbackSize)
    }

    @Test
    fun `L2 DECRC does not restore autowrap`() {
        val terminal = Terminal(10, 3)
        terminal.write("$CSI?7l${ESC}7$CSI?7h${ESC}8abcdefghijk")
        assertEquals("abcdefghij", terminal.line(0).toText())
        assertEquals("k", terminal.line(1).toText())
    }

    @Test
    fun `L3 the reports of one write go to the host in one call and the bell rings once`() {
        val host = RecordingHost()
        val terminal = Terminal(10, 3, host = host)
        terminal.write("${CSI}6n${CSI}c${CSI}5n\u0007\u0007\u0007")
        assertEquals(1, host.replyCalls)
        assertEquals(listOf("${CSI}1;1R", "$CSI?1;2c", "${CSI}0n"), host.replies)
        assertEquals(1, host.bells)
        terminal.write("x")
        assertEquals(1, host.replyCalls, "a write without a query sends nothing")
    }

    @Test
    fun `N2 a flood of queries gets at most 4 KiB of reports per write`() {
        val host = RecordingHost()
        var sent = 0
        val counting = object : TerminalHost {
            override fun reply(bytes: ByteArray) {
                sent += bytes.size
                host.reply(bytes)
            }
        }
        val terminal = Terminal(1000, 500, host = counting)
        terminal.write("${CSI}500;1000H")
        // DECREQTPARM answers 3 bytes with 20, a CPR at the far corner answers 4 with 11.
        terminal.write("${CSI}x".repeat(10_000) + "${CSI}6n".repeat(10_000))
        assertEquals(1, host.replyCalls)
        assertTrue(sent in TerminalLimits.MAX_REPLY_BYTES_PER_WRITE - 20..TerminalLimits.MAX_REPLY_BYTES_PER_WRITE, "$sent bytes")
        assertTrue(host.replies.all { it == "${CSI}2;1;1;112;112;1;0x" }, "the reports after the first dropped one are dropped too")
        terminal.write("${CSI}6n")
        assertEquals(2, host.replyCalls)
        assertEquals("${CSI}500;1000R", host.replies.last(), "the next write answers again")
    }

    @Test
    fun `N1 marks stay sorted and in order when they arrive out of order and cells move`() {
        val terminal = Terminal(10, 3)
        terminal.write("abcdef")
        terminal.write("${CSI}1;5H\u0301\u0302") // two marks on d, after the line has none
        terminal.write("${CSI}1;2H\u0303") // a mark on a, before d's in the list
        terminal.write("${CSI}1;7H\u0304") // a mark on f
        terminal.checkInvariants()
        assertEquals("a\u0303bcd\u0301\u0302ef\u0304", terminal.line(0).toText())
        terminal.write("${CSI}1;3H${CSI}2@") // ICH 2 at c: d and f move right by 2
        terminal.checkInvariants()
        assertEquals("a\u0303b  cd\u0301\u0302ef\u0304", terminal.line(0).toText())
        terminal.write("${CSI}1;2H${CSI}3P") // DCH 3 at b
        terminal.checkInvariants()
        assertEquals("a\u0303cd\u0301\u0302ef\u0304", terminal.line(0).toText())
        terminal.write("${CSI}1;3H${CSI}6@") // f pushed off the end loses its mark
        terminal.checkInvariants()
        assertEquals("a\u0303c      d\u0301\u0302e", terminal.line(0).toText())
        terminal.write("${CSI}1;9Hx") // printing over d drops its marks
        terminal.checkInvariants()
        assertEquals("a\u0303c      xe", terminal.line(0).toText())
    }
}
