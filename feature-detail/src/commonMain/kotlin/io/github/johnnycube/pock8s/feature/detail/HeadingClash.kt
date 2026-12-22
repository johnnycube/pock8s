package io.github.johnnycube.pock8s.feature.detail

/**
 * Whether a descriptor's heading could be read as one of the app's own section titles, so the screen says it is the
 * descriptor's. An exact match is not enough: "Status" with a Cyrillic a, "LabeIs" with a capital I, "Status:" or
 * "Sta tus" with a zero-width space look like the app's words and are not equal to them (A3 review). So both sides are
 * folded to a [skeleton] first. No fold knows every look-alike in Unicode, nor every accent that hides at a glance; so a
 * user's heading with any character outside printable ASCII ([isPlainAscii]) is marked too, whatever it spells.
 * Built-in descriptors are reviewed in this repository.
 */
internal object HeadingClash {
    /** True when [heading] must carry the descriptor's mark: [appSkeletons] are the [skeleton]s of the app's titles. */
    fun clashes(heading: String, appSkeletons: Set<String>, fromUser: Boolean): Boolean =
        skeleton(heading) in appSkeletons || (fromUser && !heading.all(::isPlainAscii))

    /**
     * Lower case, letters and digits only (no spaces, punctuation, format characters or other invisible ones), with the
     * common look-alikes from Cyrillic, Greek and the full-width forms turned into the Latin letter they imitate, and the
     * Latin ones that pass for each other at a glance (I, l, 1, |, dotless i; O and 0; long s; rn and m; vv and w) made one.
     */
    fun skeleton(text: String): String {
        val folded = StringBuilder(text.length)
        for (char in text.lowercase()) {
            if (isInvisible(char)) continue
            val latin = fold(char)
            if (latin.isLetterOrDigit()) folded.append(latin)
        }
        return folded.toString().replace("rn", "m").replace("vv", "w")
    }

    /** Printable ASCII: the space up to the tilde. */
    fun isPlainAscii(char: Char): Boolean = char in ' '..'~'

    private fun isInvisible(char: Char): Boolean = char.category == CharCategory.FORMAT ||
        char.category == CharCategory.CONTROL || char.category == CharCategory.NON_SPACING_MARK ||
        char.category == CharCategory.ENCLOSING_MARK || char.code in HANGUL_FILLERS

    private fun fold(char: Char): Char {
        if (char.code in FULL_WIDTH) return fold(Char(char.code - FULL_WIDTH_OFFSET).lowercaseChar())
        return LOOK_ALIKES[char] ?: char
    }

    private val HANGUL_FILLERS = setOf(0x115F, 0x1160, 0x3164)
    private val FULL_WIDTH = 0xFF01..0xFF5E
    private const val FULL_WIDTH_OFFSET = 0xFEE0

    // Code points rather than characters: the bundled fonts lack these letters, and the glyph check reads this module's
    // sources for characters the UI could draw (BundledGlyphsTest). This table only folds, it draws nothing.
    private val LOOK_ALIKES: Map<Char, Char> = listOf(
        // Cyrillic
        0x0430 to 'a', 0x0431 to 'b', 0x0432 to 'b', 0x0433 to 'r', 0x0434 to 'd', 0x0435 to 'e', 0x0451 to 'e', 0x04BB to 'h',
        0x0456 to 'l', 0x0457 to 'l', 0x0458 to 'j', 0x043A to 'k', 0x043B to 'n', 0x043C to 'm', 0x043D to 'h', 0x043E to 'o',
        0x043F to 'n', 0x0440 to 'p', 0x0441 to 'c', 0x0442 to 't', 0x0443 to 'y', 0x0444 to 'f', 0x0445 to 'x', 0x0455 to 's',
        0x0501 to 'd', 0x051B to 'q', 0x051D to 'w', 0x04CF to 'l', 0x0261 to 'g',
        // Greek
        0x03B1 to 'a', 0x03B2 to 'b', 0x03B3 to 'y', 0x03B4 to 'd', 0x03B5 to 'e', 0x03B6 to 'z', 0x03B7 to 'n', 0x03B9 to 'l',
        0x03BA to 'k', 0x03BC to 'u', 0x03BD to 'v', 0x03BF to 'o', 0x03C1 to 'p', 0x03C3 to 'o', 0x03C4 to 't', 0x03C5 to 'u',
        0x03C7 to 'x', 0x03C9 to 'w',
        // Latin that passes for another Latin letter, and digits for letters
        0x0069 to 'l', 0x0031 to 'l', 0x007C to 'l', 0x0131 to 'l', 0x0030 to 'o', 0x0035 to 's', 0x017F to 's',
    ).associate { (code, latin) -> Char(code) to latin }
}
