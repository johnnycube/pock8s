package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code

/**
 * The rules for text a descriptor brings to the screen and for the descriptor text a problem may repeat (0.5 design,
 * section 6). A descriptor is untrusted: a name it gives must read as what it is, and a problem must not become a channel
 * for its text.
 */
internal object Texts {
    /** The longest name a column, relation, section or section field may have. */
    const val MAX_NAME: Int = 40

    /** The most characters of a descriptor's text a problem repeats. */
    const val MAX_QUOTED: Int = 40

    /**
     * [text] as a problem may repeat it: at most [MAX_QUOTED] characters, cut with `\u2026`, and every character that does
     * not show as itself ([hides]) spelled out as `U+XXXX`.
     */
    fun quote(text: String): String = buildString {
        var taken = 0
        var index = 0
        while (index < text.length) {
            if (taken == MAX_QUOTED) {
                append('\u2026')
                return@buildString
            }
            val (codePoint, size) = codePointAt(text, index)
            if (hides(codePoint)) {
                append("U+").append(codePoint.toString(16).uppercase().padStart(4, '0'))
            } else {
                append(
                    text,
                    index,
                    index + size,
                )
            }
            index += size
            taken++
        }
    }

    /** Why [name] cannot name a column, relation, section or kind, or null when it can. */
    fun nameProblem(name: String, max: Int = MAX_NAME): Why? {
        if (name.isBlank()) return Why(Code.NAME_EMPTY)
        if (name.trim() != name) return Why(Code.NAME_SPACES)
        var count = 0
        var index = 0
        while (index < name.length) {
            val (codePoint, size) = codePointAt(name, index)
            if (hides(codePoint)) return Why(Code.NAME_HIDDEN_CHARACTERS)
            index += size
            count++
        }
        return if (count > max) Why(Code.NAME_TOO_LONG, "$max") else null
    }

    /**
     * A control, bidi or zero-width character, a line or paragraph separator, an invisible filler, a variation selector, a
     * tag character or a lone surrogate: the set `UntrustedText` in `ui-kit` never shows as it is, with line breaks included here.
     */
    fun hides(codePoint: Int): Boolean = when (codePoint) {
        in 0x00..0x1F, 0x7F, in 0x80..0x9F -> true
        0x00AD, 0x034F, 0x061C, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180E, 0x2800, 0x3164, 0xFFA0 -> true
        in 0x180B..0x180D, 0x180F -> true
        in 0xFE00..0xFE0F -> true
        in 0x200B..0x200F -> true
        in 0x2028..0x202E -> true
        in 0x2060..0x206F -> true
        0xFEFF -> true
        in 0xFFF9..0xFFFB -> true
        in 0xD800..0xDFFF -> true
        in 0xE0000..0xE007F -> true
        in 0xE0100..0xE01EF -> true
        else -> false
    }

    /** The code point at [index] and how many chars it takes; a lone surrogate is returned as itself. */
    private fun codePointAt(text: String, index: Int): Pair<Int, Int> {
        val high = text[index]
        if (high.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) {
            val low = text[index + 1]
            return (((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000) to 2
        }
        return high.code to 1
    }
}

/** Why something was refused: a problem's code and its arguments, before the place and the line are known. */
internal class Why(val code: Code, val args: List<String>) {
    constructor(code: Code, vararg args: String) : this(code, args.toList())

    override fun toString(): String = "$code$args"
}
