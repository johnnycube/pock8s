package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

class Utf8DecoderTest {
    private fun decode(vararg chunks: ByteArray): List<Int> {
        val decoder = Utf8Decoder()
        val out = mutableListOf<Int>()
        for (chunk in chunks) {
            var index = 0
            while (index < chunk.size) {
                val result = decoder.decode(chunk[index].toInt() and 0xFF)
                if (result >= 0) out += result
                if (!decoder.replay) index++
            }
        }
        return out
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `decodes one to four byte sequences`() {
        val text = "aé漢🚀"
        assertEquals(listOf('a'.code, 0xE9, 0x6F22, 0x1F680), decode(text.encodeToByteArray()))
    }

    @Test
    fun `a sequence split at every byte boundary decodes the same`() {
        val all = "xé漢🚀y".encodeToByteArray()
        val expected = decode(all)
        for (cut in 0..all.size) {
            assertEquals(expected, decode(all.copyOfRange(0, cut), all.copyOfRange(cut, all.size)), "cut at $cut")
        }
        assertEquals(expected, decode(*all.map { byteArrayOf(it) }.toTypedArray()), "one byte per write")
    }

    @Test
    fun `overlong forms surrogates and values above U+10FFFF become replacement characters`() {
        val fffd = Utf8Decoder.REPLACEMENT
        assertEquals(listOf(fffd, fffd), decode(bytes(0xC0, 0x80)), "overlong NUL")
        assertEquals(listOf(fffd, fffd, fffd), decode(bytes(0xE0, 0x80, 0x80)), "overlong 3 bytes")
        assertEquals(listOf(fffd, fffd, fffd), decode(bytes(0xED, 0xA0, 0x80)), "surrogate")
        assertEquals(listOf(fffd, fffd, fffd, fffd), decode(bytes(0xF4, 0x90, 0x80, 0x80)), "above U+10FFFF")
        assertEquals(listOf(fffd), decode(bytes(0xFF)))
        assertEquals(listOf(fffd), decode(bytes(0x80)), "lone continuation")
    }

    @Test
    fun `a broken sequence ends at the byte that breaks it and that byte is read again`() {
        assertEquals(listOf(Utf8Decoder.REPLACEMENT, 0x1B, '['.code), decode(bytes(0xE6, 0xBC, 0x1B, '['.code)))
        assertEquals(listOf(Utf8Decoder.REPLACEMENT, 0xE9), decode(bytes(0xE6, 0xC3, 0xA9)))
    }

    @Test
    fun `the largest code point decodes`() {
        assertEquals(listOf(0x10FFFF), decode(bytes(0xF4, 0x8F, 0xBF, 0xBF)))
    }

    @Test
    fun `the terminal prints a character split across writes once`() {
        val terminal = Terminal(10, 2)
        val bytes = "漢".encodeToByteArray()
        terminal.write(bytes, 0, 1)
        terminal.write(bytes, 1, 1)
        assertEquals("", terminal.line(0).toText(), "nothing printed before the last byte")
        terminal.write(bytes, 2, 1)
        assertEquals("漢", terminal.line(0).toText())
    }
}
