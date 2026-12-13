package io.github.johnnycube.pock8s.descriptors

import kotlin.test.Test
import kotlin.test.assertEquals

class TextsTest {
    @Test
    fun aQuoteIsCutAndSpellsOutWhatDoesNotShow() {
        assertEquals("abc", Texts.quote("abc"))
        assertEquals("x".repeat(40) + "\u2026", Texts.quote("x".repeat(41)))
        assertEquals("aU+202EbU+0000cU+200B", Texts.quote("a\u202Eb\u0000c\u200B"))
        assertEquals("\uD83D\uDE80", Texts.quote("\uD83D\uDE80"))
        assertEquals("U+D800", Texts.quote("\uD800"))
        assertEquals("U+E0041", Texts.quote("\uDB40\uDC41"))
    }
}
