package io.github.johnnycube.pock8s.ui.input

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

/** The one check of a manifest's text from the clipboard or a file (M4-8 design 2.2, 3.1). */
class TextIntakeTest {
    private fun accepted(check: TextCheck): String = assertIs<TextCheck.Accepted>(check).text.value

    private fun refused(check: TextCheck): TextRefusal = assertIs<TextCheck.Refused>(check).reason

    @Test
    fun theLimitIsInUtf8BytesAfterTheByteOrderMark() {
        val ascii = "a".repeat(TextIntake.MAX_BYTES)
        assertEquals(ascii, accepted(TextIntake.check(ascii)))
        assertEquals(TextRefusal.TOO_LARGE, refused(TextIntake.check(ascii + "a")))
        // Two bytes each: half as many characters fill the bound.
        val wide = "é".repeat(TextIntake.MAX_BYTES / 2)
        assertEquals(wide, accepted(TextIntake.check(wide)))
        assertEquals(TextRefusal.TOO_LARGE, refused(TextIntake.check(wide + "a")))
        // The mark does not count: the gateway never sees it.
        assertEquals(ascii, accepted(TextIntake.check("\uFEFF" + ascii)))
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + ascii.encodeToByteArray()
        assertEquals(ascii, accepted(TextIntake.check(bytes)))
        assertEquals(TextRefusal.TOO_LARGE, refused(TextIntake.check(bytes + byteArrayOf(0x61))))
    }

    @Test
    fun oneLeadingByteOrderMarkIsDroppedAndNoOther() {
        assertEquals("a: 1\n", accepted(TextIntake.check("\uFEFFa: 1\n")))
        assertEquals("\uFEFFa: 1\n", accepted(TextIntake.check("\uFEFF\uFEFFa: 1\n")))
        assertEquals("a: \uFEFF1\n", accepted(TextIntake.check("a: \uFEFF1\n")))
    }

    @Test
    fun strictUtf8() {
        assertEquals(TextRefusal.NOT_UTF8, refused(TextIntake.check(byteArrayOf(0x61, 0xC3.toByte(), 0x28))))
        assertEquals(TextRefusal.NOT_UTF8, refused(TextIntake.check(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0xFF.toByte()))))
        assertEquals(TextRefusal.NOT_UTF8, refused(TextIntake.check("a: \uD800\n")))
        assertEquals("a: \uD83D\uDE00\n", accepted(TextIntake.check("a: \uD83D\uDE00\n")))
    }

    @Test
    fun noControlCharacterButTabLineFeedAndCarriageReturn() {
        assertEquals("a:\tb\r\nc: d\n", accepted(TextIntake.check("a:\tb\r\nc: d\n")))
        for (code in (0 until 32) - listOf(9, 10, 13)) {
            assertEquals(TextRefusal.CONTROL_CHARACTER, refused(TextIntake.check("a: ${code.toChar()}\n")), "U+$code")
        }
        assertEquals(TextRefusal.CONTROL_CHARACTER, refused(TextIntake.check(byteArrayOf(0x61, 0x00))))
    }

    @Test
    fun anAcceptedTextIsNeverPrinted() {
        val check = TextIntake.check("password: hunter2\n")
        assertFalse("hunter2" in check.toString())
        assertFalse("hunter2" in (check as TextCheck.Accepted).text.toString())
    }
}
