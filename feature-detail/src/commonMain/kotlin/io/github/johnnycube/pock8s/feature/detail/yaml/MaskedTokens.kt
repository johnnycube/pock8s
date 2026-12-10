package io.github.johnnycube.pock8s.feature.detail.yaml

/**
 * The tokens that stand for masked values in an edited text (M4-1 design 3.3): `[OPEN]masked:<nonce>:<n>[CLOSE]`, with a nonce of
 * 32 hex digits per opening. The edit port puts the value back for each token left at its place, removes the value of a
 * token deleted, and refuses a token moved, copied or broken. The editor makes the last kind impossible to type: an edit
 * may delete a token whole, but not change part of one, and may not bring a token or the token's marker into the text.
 */
object MaskedTokens {
    /**
     * The token's brackets, U+27EA and U+27EB, as the read gateway writes them. Spelled by code point: no screen draws
     * them, and the bundled fonts lack them (BundledGlyphsTest), so the editor draws [SHOWN_OPEN] and [SHOWN_CLOSE] in
     * their place, one character for one, and a read-only line draws a label instead of the token.
     */
    val OPEN: Char = Char(0x27EA)
    val CLOSE: Char = Char(0x27EB)

    /** What the editor draws for [OPEN] and [CLOSE]: the escape markers' brackets, which every bundled font has. */
    const val SHOWN_OPEN: Char = '‹'
    const val SHOWN_CLOSE: Char = '›'

    val MARKER: String = "${OPEN}masked:"

    private val TOKEN = Regex("${OPEN}masked:[0-9a-f]{32}:(?:0|[1-9][0-9]{0,8})$CLOSE")

    /** The tokens of [text], as ranges of it, in order. */
    fun find(text: CharSequence): List<IntRange> = TOKEN.findAll(text).map { it.range }.toList()

    /** How many tokens [text] holds. */
    fun count(text: CharSequence): Int = TOKEN.findAll(text).count()

    /**
     * Whether [after] is an edit of [before] that leaves every token whole or deletes it whole and brings in none:
     * - the changed part (the common start and end of both left out) covers each token of [before] entirely or not at all;
     * - every token of [after] is one of [before], each at most once, and no marker stands outside a token.
     */
    fun allows(before: CharSequence, after: CharSequence): Boolean {
        var prefix = 0
        val shorter = minOf(before.length, after.length)
        while (prefix < shorter && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < shorter - prefix && before[before.length - 1 - suffix] == after[after.length - 1 - suffix]) suffix++
        val changedEnd = before.length - suffix
        val split = find(before).any { token ->
            val end = token.last + 1
            val outside = end <= prefix || token.first >= changedEnd
            val inside = token.first >= prefix && end <= changedEnd
            !outside && !inside
        }
        if (split) return false
        val known = find(before).map { before.subSequence(it).toString() }.toSet()
        val found = TOKEN.findAll(after).map { it.value }.toList()
        if (found.any { it !in known } || found.size != found.toSet().size) return false
        return countMarkers(after) == found.size
    }

    private fun countMarkers(text: CharSequence): Int {
        var count = 0
        var from = 0
        val string = text.toString()
        while (true) {
            val at = string.indexOf(MARKER, from)
            if (at < 0) return count
            count++
            from = at + MARKER.length
        }
    }
}
