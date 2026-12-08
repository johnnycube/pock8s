package io.github.johnnycube.pock8s.ui.clipboard

/**
 * [text] without the control characters a terminal acts on, for every copy of the app. A log line or a value from the
 * cluster can carry escape sequences, and a copy usually ends in a shell: ESC starts sequences that recolour, retitle or
 * hide text, a carriage return lets a line overwrite what precedes it, and some terminals take U+009B for ESC `[`. So
 * DEL, the C1 controls and every C0 control except tab and line feed go, which multi-line text needs. A Windows line
 * end becomes a line feed, and a lone carriage return a space, so the words on either side of it stay apart.
 *
 * Returns [text] itself when it holds none of them, which is nearly always.
 */
fun pasteSafe(text: String): String {
    if (text.none(::isUnsafe)) return text
    return buildString(text.length) {
        text.forEachIndexed { index, char ->
            when {
                char.code == CR -> if (text.getOrNull(index + 1)?.code != LF) append(' ')
                !isUnsafe(char) -> append(char)
            }
        }
    }
}

/**
 * [text] without the invisible marks `UntrustedText` adds when it draws a value: the bidi isolates around it, and the
 * zero width space and word joiner that steer line breaks. A selection copies what is drawn, marks included, so Compose's
 * own copies go through this. Removing them loses nothing of the cluster's text: `UntrustedString` draws the same
 * characters in a value as `‹U+XXXX›` markers, so in drawn text they can only be the renderer's.
 */
fun withoutRenderMarks(text: String): String {
    if (text.none(::isRenderMark)) return text
    return text.filterNot(::isRenderMark)
}

private fun isUnsafe(char: Char): Boolean = when (char.code) {
    TAB, LF -> false
    else -> char.code < FIRST_PRINTABLE || char.code in DEL..LAST_C1
}

private fun isRenderMark(char: Char): Boolean = char.code in FIRST_ISOLATE..LAST_ISOLATE || char.code == ZERO_WIDTH_SPACE ||
    char.code == WORD_JOINER

// Code points rather than char literals: the glyph check of the bundled fonts reads every char literal as drawn text.
private const val TAB = 0x09
private const val LF = 0x0A
private const val CR = 0x0D
private const val FIRST_PRINTABLE = 0x20
private const val DEL = 0x7F
private const val LAST_C1 = 0x9F
private const val ZERO_WIDTH_SPACE = 0x200B
private const val WORD_JOINER = 0x2060
private const val FIRST_ISOLATE = 0x2066
private const val LAST_ISOLATE = 0x2069
