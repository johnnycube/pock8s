package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

/** A program in a pod may be hostile. These are the classic terminal attacks and what the emulator does with them. */
class HostileInputTest {
    private val host = RecordingHost()
    private val terminal = Terminal(40, 5, host = host)

    @Test
    fun `a clipboard write is refused reported to the host and its content goes nowhere`() {
        terminal.write("$ESC]52;c;cm0gLXJmIC8K\u0007after")
        terminal.write("$ESC]52;p;?$ESC\\")
        assertEquals(2, host.clipboardRefusals)
        assertEquals(emptyList(), host.replies, "a clipboard query is not answered")
        assertEquals("after", terminal.line(0).toText())
    }

    @Test
    fun `title sequences are ignored and the title cannot be reported back`() {
        terminal.write("$ESC]0;\u0003rm -rf /\r\u0007$ESC]2;evil\u0007$ESC]1;icon\u0007")
        terminal.write("${CSI}21t${CSI}20t${CSI}19t${CSI}18t${CSI}14t${CSI}13t${CSI}11t")
        assertEquals(emptyList(), host.replies)
        assertEquals("", terminal.screenText().trim())
    }

    @Test
    fun `a hyperlink shows its text and the target is dropped`() {
        terminal.write("$ESC]8;;https://attacker.example/\u0007click me$ESC]8;;\u0007")
        assertEquals("click me", terminal.line(0).toText())
        assertEquals(emptyList(), host.replies)
    }

    @Test
    fun `colour queries and DCS requests get no answer`() {
        terminal.write("$ESC]10;?\u0007$ESC]11;?\u0007$ESC]4;1;?\u0007")
        terminal.write("${ESC}P\$qm$ESC\\${ESC}P+q544e$ESC\\")
        terminal.write("$CSI?1\$p${CSI}>q")
        assertEquals(emptyList(), host.replies)
    }

    @Test
    fun `reports never contain text the program sent`() {
        terminal.write("${CSI}6n${CSI}c${CSI}5n$ESC]0;payload\u0007${CSI}6n")
        host.replies.forEach { assertEquals(true, REPORT.matches(it), "unexpected report ${it.replace("\u001b", "ESC")}") }
    }

    @Test
    fun `huge counts are clamped to the screen`() {
        terminal.write("${CSI}65535;65535H")
        assertEquals(4 to 39, terminal.cursorRow to terminal.cursorColumn)
        terminal.write("${CSI}99999999999A${CSI}99999L${CSI}99999M${CSI}99999@${CSI}99999P${CSI}99999X${CSI}99999S${CSI}99999T")
        terminal.write("${CSI}99999I${CSI}99999Z${CSI}99999b")
        terminal.checkInvariants()
    }

    @Test
    fun `a flood of parameters intermediates and an endless OSC string cost no memory and recover`() {
        terminal.write("$CSI" + "1;".repeat(100_000) + "mok")
        terminal.write("$ESC]2;" + "x".repeat(1_000_000))
        terminal.write("${ESC}\\" + "\r\nback")
        assertEquals("back", terminal.line(1).toText())
        terminal.checkInvariants()
    }

    @Test
    fun `a full reset from the program keeps the host's scrollback bounded and the screen consistent`() {
        repeat(20) { terminal.write("line $it\r\n") }
        terminal.write("${ESC}c")
        assertEquals("", terminal.screenText().trim())
        assertEquals(0 to 0, terminal.cursorRow to terminal.cursorColumn)
        terminal.checkInvariants()
    }
}
