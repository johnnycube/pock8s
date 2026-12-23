package io.github.johnnycube.pock8s.ui.text

import io.github.johnnycube.pock8s.ui.text.UntrustedString.Segment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UntrustedStringTest {
    @Test
    fun plainNamesPassUnchanged() {
        val clean = UntrustedString.of("api-7d9f8-x2k4q")
        assertEquals(listOf(Segment.Plain("api-7d9f8-x2k4q")), clean.segments)
        assertFalse(clean.hasEscapes)
        assertEquals(0, clean.omitted)
        assertEquals("api-7d9f8-x2k4q", clean.visibleText)
    }

    @Test
    fun bidiOverridesAreShownInsteadOfApplied() {
        // "Trojan source": a right-to-left override would make `exe.txt` render as `txt.exe`.
        val text = UntrustedString.of("invoice‮txt.exe")
        assertEquals(listOf(Segment.Plain("invoice"), Segment.Escaped(0x202E), Segment.Plain("txt.exe")), text.segments)
        assertEquals("invoice‹U+202E›txt.exe", text.visibleText)
        assertTrue(text.hasEscapes)
    }

    @Test
    fun everyIsolateEmbeddingAndMarkIsEscaped() {
        val controls = listOf(0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069)
        controls.forEach { code ->
            val text = UntrustedString.of("a" + code.toChar() + "b")
            assertEquals(Segment.Escaped(code), text.segments[1], "U+${code.toString(16)}")
        }
    }

    @Test
    fun zeroWidthAndInvisibleCharactersAreEscaped() {
        val invisible = listOf(0x00AD, 0x034F, 0x180E, 0x200B, 0x200C, 0x200D, 0x2060, 0x2061, 0x2062, 0x2063, 0x2064, 0xFEFF, 0x3164)
        invisible.forEach { code ->
            assertEquals(Segment.Escaped(code), UntrustedString.of("a" + code.toChar() + "b").segments[1], "U+${code.toString(16)}")
        }
    }

    @Test
    fun controlCharactersAndLineBreaksAreEscapedInSingleLineText() {
        val text = UntrustedString.of("a\u0000b\nc\u007Fd\u009Be ")
        assertEquals(
            listOf(0x0000, 0x000A, 0x007F, 0x009B, 0x2028),
            text.segments.filterIsInstance<Segment.Escaped>().map { it.codePoint },
        )
    }

    @Test
    fun multiLineTextKeepsNewlinesButNotOtherControls() {
        val text = UntrustedString.of("first\nsecond\r\tthird", allowLineBreaks = true)
        assertEquals(
            listOf(Segment.Plain("first\nsecond"), Segment.Escaped(0x0D), Segment.Escaped(0x09), Segment.Plain("third")),
            text.segments,
        )
    }

    @Test
    fun unicodeTagCharactersCannotSmuggleHiddenText() {
        // U+E0041 is TAG LATIN CAPITAL LETTER A, invisible in most fonts.
        val tag = "ok\uDB40\uDC41"
        assertEquals(listOf(Segment.Plain("ok"), Segment.Escaped(0xE0041)), UntrustedString.of(tag).segments)
        assertEquals("ok‹U+E0041›", UntrustedString.of(tag).visibleText)
    }

    /** Invisible in the text, so they can carry bytes no one sees, as the variation selectors supplement can. */
    @Test
    fun brailleBlankAndVariationSelectorsAreEscaped() {
        val hidden = listOf(0x2800, 0x180B, 0x180C, 0x180D, 0x180F) + (0xFE00..0xFE0F)
        hidden.forEach { code ->
            assertEquals(Segment.Escaped(code), UntrustedString.of("a" + code.toChar() + "b").segments[1], "U+${code.toString(16)}")
            assertTrue(UntrustedString.hides(code), "U+${code.toString(16)}")
        }
        assertEquals("ok‹U+E0100›", UntrustedString.of("ok\uDB40\uDD00").visibleText)
    }

    /** One presentation selector right after a character with the Emoji property only picks its look: shown as it is. */
    @Test
    fun anEmojisOnePresentationSelectorIsNotMarked() {
        listOf(
            "\u2764\uFE0F",
            "\u263A\uFE0E",
            "1\uFE0F\u20E3",
            "#\uFE0F\u20E3",
            "*\uFE0E\u20E3",
            "\u00A9\uFE0F",
            "\uD83D\uDE00\uFE0F",
            "ok \u2764\uFE0F ok",
        ).forEach { text ->
            val shown = UntrustedString.of(text)
            assertFalse(shown.hasEscapes, shown.visibleText)
            assertEquals(text, shown.visibleText)
            text.indices.forEach { assertFalse(UntrustedString.hidesAt(text, it), "$text at $it") }
        }
        // Without the text around it, a selector is still a hidden character.
        assertTrue(UntrustedString.hides(0xFE0F))
    }

    /** Anywhere else, and as a run or from the other selectors, they stay marked: strung together they smuggle bytes. */
    @Test
    fun variationSelectorsAwayFromAnEmojiStayMarked() {
        mapOf(
            "x\uFE0F" to "x‹U+FE0F›",
            "\uFE0F" to "‹U+FE0F›",
            "\uFE0E\u2764" to "‹U+FE0E›\u2764",
            "\u2764\uFE0F\uFE0F" to "\u2764‹U+FE0F›‹U+FE0F›",
            "\u2764\uFE0E\uFE0F" to "\u2764‹U+FE0E›‹U+FE0F›",
            "\u2764\uFE00" to "\u2764‹U+FE00›",
            "\u2764\uFE0D" to "\u2764‹U+FE0D›",
            "\u2764\uDB40\uDD00" to "\u2764‹U+E0100›",
            "\u2764\uFE0F\uDB40\uDD00" to "\u2764‹U+FE0F›‹U+E0100›",
            "\u2764\u200B\uFE0F" to "\u2764‹U+200B›‹U+FE0F›",
            // A digit, '#' or '*' has the Emoji property, but a selector after it changes nothing seen without the keycap mark.
            "4711\uFE0E" to "4711‹U+FE0E›",
            "1\uFE0F" to "1‹U+FE0F›",
            "s3\uFE0Fcr3t" to "s3‹U+FE0F›cr3t",
            "8080\uFE0E" to "8080‹U+FE0E›",
            "#\uFE0F" to "#‹U+FE0F›",
            "*\uFE0E" to "*‹U+FE0E›",
            "1\uFE0Fx\u20E3" to "1‹U+FE0F›x\u20E3",
        ).forEach { (text, expected) ->
            assertEquals(expected, UntrustedString.of(text).visibleText, text)
            val marked = UntrustedString.of(text).segments.filterIsInstance<Segment.Escaped>().size
            var index = 0
            var hidden = 0
            while (index < text.length) {
                if (UntrustedString.hidesAt(text, index)) hidden++
                index += if (text[index].isHighSurrogate()) 2 else 1
            }
            assertEquals(marked, hidden, "hidesAt agrees with of for $text")
        }
    }

    @Test
    fun aLoneSurrogateIsEscapedAsWhatItIs() {
        assertEquals(listOf(Segment.Plain("a"), Segment.Escaped(0xD800), Segment.Plain("b")), UntrustedString.of("a\uD800b").segments)
    }

    @Test
    fun emojiAndOtherScriptsAreNotTouched() {
        val text = UntrustedString.of("café-ü-日本-עברית-🚀")
        assertFalse(text.hasEscapes)
    }

    @Test
    fun longValuesAreCappedAndSayHowMuchIsMissing() {
        val text = UntrustedString.of("x".repeat(300), maxLength = 100)
        assertEquals(listOf(Segment.Plain("x".repeat(100))), text.segments)
        assertEquals(200, text.omitted)
    }

    @Test
    fun theCapCountsCodePointsAndEscapesAlike() {
        val text = UntrustedString.of("ab‮cd", maxLength = 3)
        assertEquals(listOf(Segment.Plain("ab"), Segment.Escaped(0x202E)), text.segments)
        assertEquals(2, text.omitted)
    }
}
