package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

class AnsiParserTest {
    private class Recorder : ParserHandler {
        val events = mutableListOf<String>()

        override fun print(codePoint: Int) {
            events += "print ${codePoint.toChar()}"
        }

        override fun execute(code: Int) {
            events += "exec ${code.toString(16)}"
        }

        override fun csiDispatch(params: CsiParams, prefix: Int, intermediates: Int, final: Int) {
            val marker = if (prefix == 0) "" else prefix.toChar().toString()
            val subs = (0 until params.count).filter { params.isSub(it) }
            val sub = if (subs.isEmpty()) "" else " sub=$subs"
            val inter = if (intermediates == 0) "" else " i=${intermediates.toString(16)}"
            events += "csi $marker$params$inter ${final.toChar()}$sub"
        }

        override fun escDispatch(intermediates: Int, final: Int) {
            val inter = if (intermediates == 0) "" else "${intermediates.toChar()}"
            events += "esc $inter${final.toChar()}"
        }

        override fun oscDispatch(command: Int) {
            events += "osc $command"
        }
    }

    private fun parse(text: String): List<String> {
        val recorder = Recorder()
        val parser = AnsiParser(recorder)
        text.codePoints().forEach { parser.advance(it) }
        return recorder.events
    }

    private fun String.codePoints(): List<Int> {
        val out = mutableListOf<Int>()
        var index = 0
        while (index < length) {
            val char = this[index]
            if (char.isHighSurrogate() && index + 1 < length) {
                out += ((char.code - 0xD800) shl 10) + (this[index + 1].code - 0xDC00) + 0x10000
                index += 2
            } else {
                out += char.code
                index++
            }
        }
        return out
    }

    @Test
    fun `prints and executes controls and dispatches sequences`() {
        assertEquals(listOf("print a", "exec d", "exec a", "csi 1;2 H", "esc 7"), parse("a\r\n${CSI}1;2H${ESC}7"))
    }

    @Test
    fun `private markers intermediates and empty parameters`() {
        assertEquals(listOf("csi ?1049 h"), parse("$CSI?1049h"))
        assertEquals(listOf("csi 2 i=20 q"), parse("${CSI}2 q"))
        assertEquals(listOf("csi 0;5 r"), parse("$CSI;5r"))
        assertEquals(listOf("csi  m"), parse("${CSI}m"))
        assertEquals(listOf("esc (0"), parse("$ESC(0"))
    }

    @Test
    fun `colons mark sub-parameters`() {
        assertEquals(listOf("csi 38;2;0;1;2;3 m sub=[1, 2, 3, 4, 5]"), parse("${CSI}38:2::1:2:3m"))
    }

    @Test
    fun `a private marker after a parameter sends the sequence to CSI IGNORE`() {
        assertEquals(listOf("print x"), parse("${CSI}1?hx"))
    }

    @Test
    fun `parameters are clamped and their count is bounded`() {
        assertEquals(listOf("csi 65535 A"), parse("${CSI}99999999999999999999A"))
        val many = (1..100).joinToString(";")
        val event = parse("$CSI${many}m").single()
        assertEquals(TerminalLimits.MAX_PARAMS, event.removePrefix("csi ").removeSuffix(" m").split(";").size)
    }

    @Test
    fun `a sequence with too many intermediates is ignored`() {
        assertEquals(listOf("print x"), parse("$CSI!!!px"))
        assertEquals(listOf("print x"), parse("$ESC(((Bx"))
    }

    @Test
    fun `controls inside a sequence execute and the sequence goes on`() {
        assertEquals(listOf("exec 8", "csi 2 C"), parse("${CSI}2\bC"))
    }

    @Test
    fun `CAN and SUB abort a sequence`() {
        assertEquals(listOf("exec 18", "print A"), parse("${CSI}12\u0018A"))
        assertEquals(listOf("exec 1a", "print B"), parse("$ESC(\u001aB"))
    }

    @Test
    fun `ESC inside a sequence starts a new one`() {
        assertEquals(listOf("csi 3 m"), parse("${CSI}12${CSI}3m"))
    }

    @Test
    fun `OSC strings end with BEL or ST and keep only their number`() {
        assertEquals(listOf("osc 0", "print x"), parse("$ESC]0;title\u0007x"))
        assertEquals(listOf("osc 52", "esc \\", "print x"), parse("$ESC]52;c;aGVsbG8=$ESC\\x"))
        assertEquals(listOf("osc 8", "print l"), parse("$ESC]8;;https://example.com\u0007l"))
        assertEquals(listOf("osc -1"), parse("$ESC]x;y\u0007"))
        assertEquals(listOf("osc -1"), parse("$ESC]1234567;y\u0007"), "more digits than a command has")
        assertEquals(listOf("osc 112"), parse("$ESC]112\u0007"))
    }

    @Test
    fun `an unterminated OSC string swallows text but nothing is stored`() {
        val events = parse("$ESC]2;" + "A".repeat(100_000))
        assertEquals(emptyList(), events)
    }

    @Test
    fun `DCS SOS PM and APC strings are skipped to ST`() {
        assertEquals(listOf("esc \\", "print x"), parse("${ESC}P1\$qm$ESC\\x"))
        assertEquals(listOf("esc \\", "print y"), parse("${ESC}_apc payload$ESC\\y"))
        assertEquals(listOf("esc \\", "print z"), parse("${ESC}^pm$ESC\\z"))
        assertEquals(listOf("esc \\", "print w"), parse("${ESC}Xsos$ESC\\w"))
    }

    @Test
    fun `C1 controls as code points act as their 7-bit forms`() {
        assertEquals(listOf("csi 5 A"), parse("\u009b5A"))
        assertEquals(listOf("osc 0", "print x"), parse("\u009d0;t\u009cx"))
        assertEquals(listOf("exec 84"), parse("\u0084"))
    }

    @Test
    fun `DEL is ignored and wide characters print`() {
        assertEquals(listOf("print a", "print 漢"), parse("a\u007f漢"))
    }
}
