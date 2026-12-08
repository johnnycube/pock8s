package io.github.johnnycube.pock8s.terminal

/**
 * A streaming UTF-8 decoder. The exec session hands over frames of any size, so a character may be split across two
 * writes; the decoder keeps its state between them.
 *
 * Invalid input follows the WHATWG Encoding Standard: each maximal invalid subpart becomes one U+FFFD, and a byte that
 * cannot continue a sequence ends it and is then read again on its own. So an ESC in the middle of a broken sequence
 * still starts a control sequence, overlong forms and surrogates are refused, and nothing above U+10FFFF comes out.
 */
internal class Utf8Decoder {
    private var codePoint = 0
    private var needed = 0
    private var lower = 0x80
    private var upper = 0xBF

    /** True when the last byte passed to [decode] was not consumed and must be passed again. */
    var replay: Boolean = false
        private set

    /** Returns the next code point, or [NEED_MORE]. Read [replay] after every call. */
    fun decode(byte: Int): Int {
        replay = false
        if (needed == 0) {
            when (byte) {
                in 0x00..0x7F -> return byte
                in 0xC2..0xDF -> {
                    needed = 1
                    codePoint = byte and 0x1F
                }
                in 0xE0..0xEF -> {
                    if (byte == 0xE0) lower = 0xA0
                    if (byte == 0xED) upper = 0x9F
                    needed = 2
                    codePoint = byte and 0x0F
                }
                in 0xF0..0xF4 -> {
                    if (byte == 0xF0) lower = 0x90
                    if (byte == 0xF4) upper = 0x8F
                    needed = 3
                    codePoint = byte and 0x07
                }
                else -> return REPLACEMENT
            }
            return NEED_MORE
        }
        if (byte < lower || byte > upper) {
            reset()
            replay = true
            return REPLACEMENT
        }
        lower = 0x80
        upper = 0xBF
        codePoint = (codePoint shl 6) or (byte and 0x3F)
        needed--
        if (needed > 0) return NEED_MORE
        val result = codePoint
        codePoint = 0
        return result
    }

    /** True between the first and the last byte of a sequence. */
    val isIdle: Boolean get() = needed == 0

    fun reset() {
        codePoint = 0
        needed = 0
        lower = 0x80
        upper = 0xBF
    }

    companion object {
        const val NEED_MORE: Int = -1
        const val REPLACEMENT: Int = 0xFFFD
    }
}
