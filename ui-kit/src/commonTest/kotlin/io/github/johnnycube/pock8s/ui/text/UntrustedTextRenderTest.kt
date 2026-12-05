package io.github.johnnycube.pock8s.ui.text

import androidx.compose.ui.text.SpanStyle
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
}
