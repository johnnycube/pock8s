package io.github.johnnycube.pock8s.terminal

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Real output of vim 9.2 and less 710 at 40 by 10 with TERM=xterm-256color, recorded with `script` (util-linux) on
 * 8 December 2026: vim opens a three-line file and quits with `:q`, less pages a 50-line log with `j`, `G` and `q`.
 * The recordings hold what a pod would send, queries included (DA2, CPR, OSC 10 and 11, XTMODKEYS, DCS). They are
 * resources, so this test is a JVM test.
 */
class RecordedSessionTest {
    private fun session(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/sessions/$name")) { "missing resource $name" }.use { it.readBytes() }

    /** Writes in random pieces, as frames of an exec stream arrive. */
    private fun Terminal.writeInPieces(bytes: ByteArray, random: Random) {
        var offset = 0
        while (offset < bytes.size) {
            val length = random.nextInt(1, 64).coerceAtMost(bytes.size - offset)
            write(bytes, offset, length)
            offset += length
        }
    }

    private fun ByteArray.indexOf(text: String): Int {
        val needle = text.encodeToByteArray()
        return (0..size - needle.size).first { start -> needle.indices.all { this[start + it] == needle[it] } }
    }

    private val prompt = "$ cat notes.txt\r\nhello\r\nworld\r\nthird line\r\n$ vi notes.txt\r\n"

    @Test
    fun `vim draws its screen, answers only fixed reports, and the shell comes back`() {
        repeat(5) { seed ->
            val host = RecordingHost()
            val terminal = Terminal(40, 10, host = host)
            terminal.write(prompt)
            val shell = terminal.screenText()
            val shellCursor = terminal.cursorRow to terminal.cursorColumn
            val bytes = session("vim-40x10.bin")
            val quit = bytes.indexOf("\u001b[?1049l")

            terminal.writeInPieces(bytes.copyOfRange(0, quit), Random(seed))
            assertTrue(terminal.isAlternateScreen)
            terminal.assertScreen(
                """
                |hello
                |world
                |third line
                |~
                |~
                |~
                |~
                |~
                |~
                """,
            )
            assertEquals(TerminalColor.indexed(12), terminal.line(3).style(0).foreground, "vim's blue tildes")
            assertTrue(terminal.inputModes.applicationCursorKeys.not(), "vim reset DECCKM before it left")
            // vim prints U+25BD and asks where the cursor went: one column on, so ambiguous width is single, as decided.
            assertEquals(listOf("${CSI}2;2R", "${CSI}3;1R", "$CSI>0;0;0c"), host.replies)

            terminal.writeInPieces(bytes.copyOfRange(quit, bytes.size), Random(seed))
            assertFalse(terminal.isAlternateScreen)
            assertEquals(shell, terminal.screenText())
            assertEquals(shellCursor, terminal.cursorRow to terminal.cursorColumn)
            assertTrue(terminal.isCursorVisible)
            assertEquals(InputModes(), terminal.inputModes)
            terminal.checkInvariants()
        }
    }

    @Test
    fun `vim's screen before the quit command shows the file and the ruler`() {
        val terminal = Terminal(40, 10)
        val bytes = session("vim-40x10.bin")
        terminal.write(bytes, 0, bytes.indexOf("\u001b[?25l\u001b[10;1H\u001b[K\u001b[10;1H:q"))
        assertEquals("<t\" 3L, 23B           1,1           All", terminal.line(9).toText())
        assertEquals(0 to 0, terminal.cursorRow to terminal.cursorColumn)
        assertTrue(terminal.isCursorVisible)
        assertTrue(terminal.inputModes.applicationCursorKeys)
        assertTrue(terminal.inputModes.bracketedPaste)
    }

    @Test
    fun `less pages to the end of the log and leaves the shell as it was`() {
        val terminal = Terminal(40, 10)
        terminal.write("$ less big.log\r\n")
        val bytes = session("less-40x10.bin")
        val quit = bytes.indexOf("\u001b[?1l")

        terminal.writeInPieces(bytes.copyOfRange(0, quit), Random(7))
        assertTrue(terminal.isAlternateScreen)
        assertTrue(terminal.inputModes.applicationCursorKeys)
        assertEquals("log line 42", terminal.line(0).toText())
        assertEquals("log line 50", terminal.line(8).toText())

        terminal.writeInPieces(bytes.copyOfRange(quit, bytes.size), Random(7))
        assertFalse(terminal.isAlternateScreen)
        terminal.assertScreen(
            """
            |$ less big.log
            """,
        )
        assertEquals(1 to 0, terminal.cursorRow to terminal.cursorColumn)
        assertEquals(0, terminal.scrollbackSize)
    }
}
