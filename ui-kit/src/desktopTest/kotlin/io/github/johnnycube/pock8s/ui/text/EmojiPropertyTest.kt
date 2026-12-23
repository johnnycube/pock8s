package io.github.johnnycube.pock8s.ui.text

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The ranges of [EmojiProperty] are the JDK's `Character.isEmoji` for every code point. A newer JDK with a newer Unicode
 * fails this until the ranges are made again from it (each range of `Character.isEmoji`, as `start-end` in hexadecimal).
 */
class EmojiPropertyTest {
    @Test
    fun theRangesAreTheJdksEmojiProperty() {
        val differ = (0..Character.MAX_CODE_POINT).filter { EmojiProperty.isEmoji(it) != Character.isEmoji(it) }
        assertEquals(emptyList(), differ.take(LISTED).map { "U+" + it.toString(HEX).uppercase() }, "${differ.size} code points differ")
        assertEquals(false, EmojiProperty.isEmoji(-1))
    }

    private companion object {
        const val LISTED = 20
        const val HEX = 16
    }
}
