package io.github.johnnycube.pock8s.ui.text

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.test.Test
import kotlin.test.assertEquals

/** The bidi isolation of [UntrustedText]. Screenshots cannot cover it: the bundled fonts have no right-to-left script. */
class UntrustedTextRenderTest {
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
    fun highlightsMarkMatchesInPlainRunsOnly() {
        val marked = SpanStyle(fontWeight = FontWeight.Bold)
        val value = UntrustedString.of("error\u0000error ok")
        val rendered = render(value, SpanStyle(), omitted = null, highlight = Regex("error"), highlightStyle = marked)
        val spans = rendered.spanStyles.filter { it.item == marked }.map { rendered.text.substring(it.start, it.end) }
        assertEquals(listOf("error", "error"), spans)
        assertEquals("⁨error‹U+0000›error ok⁩", rendered.text)
    }
}
