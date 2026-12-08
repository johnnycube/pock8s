package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

/** vttest, menu 3 "Test of character sets": G0 to G3 designation, SO and SI, single shifts, DEC Special Graphics. */
class VttestCharacterSetsTest {
    private val graphicsRange = (0x5F..0x7E).map { it.toChar() }.joinToString("")

    @Test
    fun `each designated set shows its glyphs for the same bytes`() {
        val terminal = Terminal(80, 24)
        terminal.write("${ESC}(B" + graphicsRange + tty("\n"))
        terminal.write("${ESC}(A" + "#" + graphicsRange + tty("\n"))
        terminal.write("${ESC}(0" + graphicsRange + tty("\n"))
        terminal.write("${ESC}(B" + "back")

        terminal.assertScreen(
            """
            |_`abcdefghijklmnopqrstuvwxyz{|}~
            |£_`abcdefghijklmnopqrstuvwxyz{|}~
            |${" "}◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·
            |back
            """,
        )
    }

    @Test
    fun `a box drawn in the line drawing set through SO and SI`() {
        val terminal = Terminal(20, 5)
        terminal.write("${ESC})0")
        terminal.write("\u000elqqqqk\u000f" + tty(" box\n"))
        terminal.write("\u000ex    x\u000f" + tty("\n"))
        terminal.write("\u000emqqqqj\u000f")

        terminal.assertScreen(
            """
            |┌────┐ box
            |│    │
            |└────┘
            """,
        )
    }

    @Test
    fun `a single shift maps one character from G2 or G3`() {
        val terminal = Terminal(20, 5)
        terminal.write("${ESC}*0${ESC}+A")
        terminal.write("${ESC}Nqq${ESC}O##")
        assertEquals("─q£#", terminal.line(0).toText())
    }

    @Test
    fun `locking shifts to G2 and G3 stay until shifted back`() {
        val terminal = Terminal(20, 5)
        terminal.write("${ESC}*0${ESC}nqq\u000fqq")
        assertEquals("──qq", terminal.line(0).toText())
    }

    @Test
    fun `characters outside ASCII are never mapped`() {
        val terminal = Terminal(20, 5)
        terminal.write("${ESC}(0" + "äq")
        assertEquals("ä─", terminal.line(0).toText())
    }
}
