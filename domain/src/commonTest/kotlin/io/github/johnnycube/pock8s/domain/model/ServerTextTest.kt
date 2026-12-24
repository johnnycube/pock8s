package io.github.johnnycube.pock8s.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** M16: what a server says is cut before a failure carries it to a screen. */
class ServerTextTest {
    @Test
    fun aShortTextStaysAndALongOneIsCut() {
        val fits = "x".repeat(MAX_SERVER_TEXT)
        assertEquals(fits, fits.serverText())
        assertEquals("x".repeat(MAX_SERVER_TEXT - 1) + "\u2026", (fits + "y").serverText())
    }

    @Test
    fun aSurrogatePairIsNeverSplit() {
        val cut = ("x".repeat(MAX_SERVER_TEXT - 2) + "\uD83D\uDE00".repeat(2)).serverText()
        assertFalse(cut.any { it.isSurrogate() })
        assertEquals(MAX_SERVER_TEXT - 1, cut.length)
    }
}
