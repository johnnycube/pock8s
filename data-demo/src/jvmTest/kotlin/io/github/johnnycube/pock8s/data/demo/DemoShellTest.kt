package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.TerminalSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The shell's script, key by key. */
class DemoShellTest {
    private val printed = StringBuilder()
    private val exits = mutableListOf<Int>()
    private val shell = DemoShell("web-1", TerminalSize(20, 5), { printed.append(it) }, { exits += it })

    init {
        assertEquals("demo shell: nothing runs here, try help\r\n$ ", printed.toString())
        printed.clear()
    }

    /** What the shell prints for [keys]. */
    private fun type(keys: String): String {
        printed.clear()
        shell.receive(keys.encodeToByteArray())
        return printed.toString()
    }

    @Test
    fun commandsAnswer() {
        assertEquals("echo  a  b\r\na b\r\n$ ", type("echo  a  b\r"))
        assertEquals("printf x\r\nx$ ", type("printf x\n"))
        assertEquals("hostname\r\nweb-1\r\n$ ", type("hostname\r"))
        assertEquals("stty size\r\n5 20\r\n$ ", type("stty size\r"))
        assertEquals("seq 3\r\n1\r\n2\r\n3\r\n$ ", type("seq 3\r"))
        assertEquals("seq\r\n$ ", type("seq\r"))
        assertEquals("\r\n$ ", type("\r"))
        assertEquals("rm -rf /\r\nsh: rm: not found\r\n$ ", type("rm -rf /\r"))
        assertTrue("\u001b[31mred\u001b[0m" in type("colors\r"))
        assertTrue("vi <file>" in type("help\r"))
        assertTrue(type("seq 999999999\r").endsWith("\n10000\r\n$ "), "a bound on what one line prints")
    }

    @Test
    fun aLineIsEdited() {
        assertEquals("ab\b \bc", type("ab\u007fc"))
        assertEquals("\r\nsh: ac: not found\r\n$ ", type("\r"))
        assertEquals("", type("\b"), "nothing left to delete")
        assertEquals("half^C\r\n$ ", type("half\u0003"))
        assertEquals("", type("\t\u001b[A\u001bOB\u001b"), "keys the shell does not use")
        assertEquals("x", type("x\u0004"), "Ctrl-D ends only an empty line")
        type("\u0003\u0004")
        assertEquals(listOf(0), exits)
        type("exit 7\r")
        assertEquals(listOf(0, 7), exits)
    }

    /** Bytes come in pieces of any size: a character or a key may be cut anywhere. */
    @Test
    fun cutCharactersAndKeysAreJoined() {
        printed.clear()
        for (byte in "echo \u00e4".encodeToByteArray()) shell.receive(byteArrayOf(byte))
        for (piece in listOf("\u001b[", "200", "~!\u001b[20", "1~\r")) shell.receive(piece.encodeToByteArray())
        assertEquals("echo \u00e4!\r\n\u00e4!\r\n$ ", printed.toString())
        type("echo ")
        for (byte in "\u20ac\uD83D\uDE00".encodeToByteArray()) shell.receive(byteArrayOf(byte))
        assertEquals("\b \b\r\n\u20ac\r\n$ ", type("\u007f\r"), "a character of two places goes at once")
    }

    @Test
    fun viEditsSavesAndOpensAgain() {
        val opened = type("vi note\r")
        assertTrue("\u001b[?1049h\u001b[?1h" in opened && "\"note\"" in opened && "~" in opened, opened)
        assertTrue("-- INSERT --" in type("i"))
        assertTrue("one\u001b[2;1Htwo" in type("one\rtwox\u007f"))
        assertFalse("INSERT" in type("\u001b"))
        assertEquals("", type("z"), "a key without a meaning")
        assertTrue(":w" in type(":wx\u007f"))
        assertTrue("\"note\"" in type("\r"))
        assertTrue(type(":q\r").endsWith("\u001b[?1l\u001b[?1049l$ "))
        assertTrue("one\u001b[2;1Htwo" in type("vi note\r"))
        type("i!\u001b:q!\r")
        assertFalse("two!" in type("vi note\r"), "left without saving")
        assertTrue("\u001b[?1049l" in type(":wq\r"))
        assertTrue("\"untitled\"" in type("vi\r"))
        printed.clear()
        shell.resize(TerminalSize(20, 3))
        assertTrue("\u001b[3;1H\"untitled\"" in printed, "drawn again for the new size")
        assertTrue(type("i1\r2\r3\r4").endsWith("\u001b[2;2H"), "the end of the text stays on the screen")
    }
}
