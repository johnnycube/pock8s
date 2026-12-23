package io.github.johnnycube.pock8s.ui.text

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlin.test.Test
import kotlin.test.assertEquals

/** The bidi isolation of [UntrustedText]. Screenshots cannot cover it: the bundled fonts have no right-to-left script. */
class UntrustedTextRenderTest {
    @Test
    fun moreThanOneLineEndsWithAnEllipsisInsteadOfAMiddleOrStartOne() {
        // Android draws those only on one line and clips longer text without a mark (UntrustedTextEllipsisTest).
        assertEquals(TextOverflow.Ellipsis, overflowFor(2, TextOverflow.MiddleEllipsis))
        assertEquals(TextOverflow.Ellipsis, overflowFor(4, TextOverflow.StartEllipsis))
        assertEquals(TextOverflow.Clip, overflowFor(Int.MAX_VALUE, TextOverflow.Clip))
        assertEquals(TextOverflow.MiddleEllipsis, overflowFor(1, TextOverflow.MiddleEllipsis))
    }

    @Test
    fun rightToLeftTextIsIsolatedAndKeptAsItIs() {
        val rendered = render(UntrustedString.of("שלום-api"), SpanStyle(), omitted = null)
        assertEquals("⁨שלום-api⁩", rendered.text)
    }

    @Test
    fun escapesStayInsideTheIsolateAndTheOmittedCountOutside() {
        val rendered = render(UntrustedString.of("a‮bc", maxLength = 2), SpanStyle(), omitted = "1 more")
        assertEquals("⁨a‹U+202E›⁩ …1 more", rendered.text)
    }

    @Test
    fun highlightsMarkTheMatchedCharactersOfTheRawString() {
        val accent = SpanStyle(fontWeight = FontWeight.SemiBold)
        val rendered = render(UntrustedString.of("kube-system"), SpanStyle(), omitted = null, listOf(0..0, 5..7), accent)
        // The isolate opens the text, so every range sits one char later.
        assertEquals(listOf(AnnotatedString.Range(accent, 1, 2), AnnotatedString.Range(accent, 6, 9)), rendered.spanStyles)
    }

    @Test
    fun highlightsAfterAnEscapeStillMarkTheirOwnCharacters() {
        val accent = SpanStyle(fontWeight = FontWeight.SemiBold)
        val escape = SpanStyle(fontWeight = FontWeight.Normal)
        val rendered = render(UntrustedString.of("a\u200Bbc"), escape, omitted = null, listOf(2..3), accent)
        assertEquals("\u2068a‹U+200B›bc\u2069", rendered.text)
        assertEquals(AnnotatedString.Range(accent, 10, 12), rendered.spanStyles.single { it.item == accent })
    }

    @Test
    fun highlightsMarkMatchesInPlainRunsOnly() {
        val marked = SpanStyle(fontWeight = FontWeight.Bold)
        val value = UntrustedString.of("error\u0000error ok")
        val rendered = render(value, SpanStyle(), omitted = null, match = Regex("error"), matchStyle = marked)
        val spans = rendered.spanStyles.filter { it.item == marked }.map { rendered.text.substring(it.start, it.end) }
        assertEquals(listOf("error", "error"), spans)
        assertEquals("⁨error‹U+0000›error ok⁩", rendered.text)
    }

    /** A long API group wraps after a dot. The break is the renderer's: the same character in the value stays an escape. */
    @Test
    fun softBreaksFollowTheNamedCharactersAndMoveTheHighlightsWithThem() {
        val accent = SpanStyle(fontWeight = FontWeight.SemiBold)
        val rendered = render(
            UntrustedString.of("widgets.example.com"),
            SpanStyle(),
            omitted = null,
            highlights = listOf(8..14),
            highlightStyle = accent,
            softBreakAfter = ".",
        )
        assertEquals("\u2068widgets.\u200Bexample.\u200Bcom\u2069", rendered.text)
        val marked = rendered.spanStyles.single { it.item == accent }
        assertEquals("example", rendered.text.substring(marked.start, marked.end))

        assertEquals("\u2068a.\u2069", render(UntrustedString.of("a."), SpanStyle(), omitted = null, softBreakAfter = ".").text)
        val hostile = render(UntrustedString.of("a.\u200Bb"), SpanStyle(), omitted = null, softBreakAfter = ".")
        assertEquals("\u2068a.‹U+200B›b\u2069", hostile.text)
    }

    /** A command breaks at its spaces: `--as-group=ops` stays one word on screen, as it is one word in a shell. */
    @Test
    fun aTextThatBreaksAtSpacesOnlyJoinsItsPunctuationToWhatFollows() {
        val rendered = render(UntrustedString.of("can-i -n shop --as=a@b.c"), SpanStyle(), omitted = null, breakAtSpacesOnly = true)
        val j = "\u2060"
        assertEquals("\u2068can-${j}i -${j}n shop -$j-${j}as=${j}a@${j}b.${j}c\u2069", rendered.text)
        // The joiner is the renderer's: one in the value is still an escape.
        val hostile = render(UntrustedString.of("a-\u2060b"), SpanStyle(), omitted = null, breakAtSpacesOnly = true)
        assertEquals("\u2068a-‹U+2060›b\u2069", hostile.text)
    }
}
