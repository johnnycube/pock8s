package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.TerminalSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The shell's script, key by key. */
class DemoShellTest {
    private val printed = StringBuilder()
    private val exits = mutableListOf<Int>()
    private var now = Instant.parse("2026-12-05T09:05:07.25Z")
    private val shell = DemoShell("web-1", TerminalSize(20, 5), { now }, { printed.append(it) }, { exits += it })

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
        assertEquals("rm -rf /\r\nsh: rm: not in the demo shell, try help\r\n$ ", type("rm -rf /\r"))
        assertTrue("\u001b[31mred\u001b[0m" in type("colors\r"))
        assertTrue("vi <file>" in type("help\r"))
        assertTrue(type("seq 999999999\r").endsWith("\n10000\r\n$ "), "a bound on what one line prints")
    }

    /** What [command] prints, without its echo and the next prompt. */
    private fun answer(command: String): String = type("$command\r").removePrefix("$command\r\n").removeSuffix("$ ").removeSuffix("\r\n")

    /** What most people type first has an answer, made up like everything else, and `help` names each of them. */
    @Test
    fun theFirstCommandsOfMostPeopleAnswer() {
        assertEquals("/app", answer("pwd"))
        assertEquals("demo", answer("whoami"))
        assertEquals("uid=1000(demo) gid=1000(demo) groups=1000(demo)", answer("id"))
        assertEquals("Linux", answer("uname"))
        assertEquals("Linux web-1 6.12.0-demo aarch64 Linux", answer("uname -a"))
        val environment = answer("env").split("\r\n")
        assertTrue("HOSTNAME=web-1" in environment && "KUBERNETES_SERVICE_HOST=203.0.113.1" in environment, "$environment")
        assertTrue("/app/server" in answer("ps") && "overlay" in answer("df"))
        assertEquals("Sat Dec  5 09:05:07 UTC 2026", answer("date"))
        now = Instant.parse("2028-02-29T23:59:59Z")
        assertEquals("Tue Feb 29 23:59:59 UTC 2028", answer("date"))
        val help = answer("help")
        val named = listOf("ls", "cat", "vi", "pwd", "whoami", "id", "env", "ps", "df", "date", "uname") +
            listOf("hostname", "echo", "printf", "stty", "colors", "seq", "exit")
        for (word in named) assertTrue(Regex("(^|, |\\n)$word\\b").containsMatchIn(help), "$word in $help")
        for (word in named - setOf("vi", "exit")) assertFalse("not in the demo shell" in answer(word), word)
    }

    /** `ls` and `cat` know the files that are there and those `vi` has saved, by any way to write their path. */
    @Test
    fun filesAreListedAndRead() {
        assertEquals("readme.txt", answer("ls"))
        assertTrue(answer("cat readme.txt").startsWith("This shell is a script inside pock8s."))
        assertEquals("NAME=\"Demo Linux\"\r\nID=demo", answer("cat /etc/os-release"))
        type("vi notes\r")
        type("ione\rtwo\u001b")
        type(":wq\r")
        assertEquals("notes  readme.txt", answer("ls -la"))
        for (path in listOf("notes", "./notes", "/app/notes")) assertEquals("one\r\ntwo", answer("cat $path"))
        assertEquals("notes  readme.txt", answer("ls /app/"))
        assertEquals("notes", answer("ls notes"))
        assertEquals("app  bin  dev  etc  home  proc  tmp  usr  var", answer("ls /"))
        assertEquals("os-release", answer("ls /etc"))
        assertEquals("", answer("ls /tmp"))
        assertEquals("ls: /none: No such file or directory", answer("ls /none"))
        assertEquals("cat: none: No such file or directory", answer("cat none"))
        assertEquals("cat: name a file, ls shows some", answer("cat"))
    }

    @Test
    fun aLineIsEdited() {
        assertEquals("ab\b \bc", type("ab\u007fc"))
        assertEquals("\r\nsh: ac: not in the demo shell, try help\r\n$ ", type("\r"))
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
