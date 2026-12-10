package io.github.johnnycube.pock8s.feature.detail.yaml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The editor keeps a masked value's token whole: deleted as a whole or left alone, never split, typed or pasted. */
class MaskedTokensTest {
    private val nonce = "0123456789abcdef0123456789abcdef"
    private val token = "${MaskedTokens.MARKER}$nonce:12${MaskedTokens.CLOSE}"
    private val other = "${MaskedTokens.MARKER}$nonce:13${MaskedTokens.CLOSE}"
    private val text = "data:\n  password: $token\n  user: $other\n"

    @Test
    fun tokensAreFoundWithTheirRanges() {
        val found = MaskedTokens.find(text)
        assertEquals(listOf(token, other), found.map { text.substring(it) })
        assertEquals(2, MaskedTokens.count(text))
        assertEquals(0, MaskedTokens.count("${MaskedTokens.MARKER}xyz:1${MaskedTokens.CLOSE}"), "not a token: no nonce")
    }

    @Test
    fun anEditBesideTheTokensIsAllowed() {
        assertTrue(MaskedTokens.allows(text, text.replace("user:", "login:")))
        assertTrue(MaskedTokens.allows(text, "# note\n$text"))
        assertTrue(MaskedTokens.allows(text, text + "  host: db\n"))
    }

    @Test
    fun aTokenMayBeDeletedWhole() {
        assertTrue(MaskedTokens.allows(text, text.replace(token, "")))
        assertTrue(MaskedTokens.allows(text, text.replace("  password: $token\n", "")))
    }

    @Test
    fun aTokenCannotBeSplitOrChanged() {
        assertFalse(MaskedTokens.allows(text, text.replace(":12${MaskedTokens.CLOSE}", ":1${MaskedTokens.CLOSE}")), "changed inside")
        assertFalse(MaskedTokens.allows(text, text.replace(token, token.dropLast(1))), "its end cut")
        assertFalse(MaskedTokens.allows(text, text.replace(token, token.take(10) + "x" + token.drop(10))), "typed into")
        // A deletion that starts before the token and ends inside it.
        val start = text.indexOf(token)
        assertFalse(MaskedTokens.allows(text, text.removeRange(start - 3, start + 5)))
    }

    @Test
    fun aTokenCannotBeCopiedPastedOrTyped() {
        assertFalse(MaskedTokens.allows(text, text + "  copy: $token\n"), "copied")
        val madeUp = "  new: ${MaskedTokens.MARKER}ffffffffffffffffffffffffffffffff:3${MaskedTokens.CLOSE}\n"
        assertFalse(MaskedTokens.allows(text, text + madeUp), "made up")
        assertFalse(MaskedTokens.allows(text, text + "  half: ${MaskedTokens.MARKER}"), "a bare marker")
        // Two tokens swapped in one step: the text differs inside each token, so it is refused like any change of one.
        // A move in two steps fails at the paste, and the edit port would refuse a moved token anyway (TOKEN_MISPLACED).
        assertFalse(MaskedTokens.allows(text, text.replace(token, "#").replace(other, token).replace("#", other)), "swapped")
    }
}
