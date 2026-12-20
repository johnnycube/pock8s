package io.github.johnnycube.pock8s.ui.input

/**
 * The one check of a manifest's text as it enters the app, from the clipboard or from a file (M4-8 design 2.2 and 3.1),
 * before any of it reaches the editor: at most [MAX_BYTES] in UTF-8, strict UTF-8 (no lone surrogate, no malformed
 * byte), one leading byte order mark dropped, so the editor's columns are the gateway's, and no C0 control character
 * but tab, line feed and carriage return. A refusal names the rule, never the text.
 */
object TextIntake {
    /** The read gateway's own bound for a manifest: 512 KiB of UTF-8. */
    const val MAX_BYTES: Int = 512 * 1024

    /** The byte order mark's three bytes in UTF-8, which a file may carry before its first line. */
    const val BOM_BYTES: Int = 3

    private const val BOM: Char = '\uFEFF'
    private const val SPACE = 32

    fun check(text: String): TextCheck {
        val body = if (text.firstOrNull() == BOM) text.substring(1) else text
        // Counted in UTF-8 as the gateway counts it; a text longer in chars than the bound is longer in bytes too.
        if (body.length > MAX_BYTES) return TextCheck.Refused(TextRefusal.TOO_LARGE)
        val bytes = try {
            body.encodeToByteArray(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            return TextCheck.Refused(TextRefusal.NOT_UTF8)
        }
        if (bytes.size > MAX_BYTES) return TextCheck.Refused(TextRefusal.TOO_LARGE)
        if (body.any { it.code < SPACE && it != '\t' && it != '\n' && it != '\r' }) return TextCheck.Refused(TextRefusal.CONTROL_CHARACTER)
        return TextCheck.Accepted(IntakeText(body))
    }

    /** A file's bytes: bounded before they are decoded, decoded as strict UTF-8, then [check]ed as text. */
    fun check(bytes: ByteArray): TextCheck {
        if (bytes.size > MAX_BYTES + BOM_BYTES) return TextCheck.Refused(TextRefusal.TOO_LARGE)
        val text = try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            return TextCheck.Refused(TextRefusal.NOT_UTF8)
        }
        return check(text)
    }
}

/**
 * A text [TextIntake] accepted: only the check makes one, so whatever takes it knows the rules hold. It may hold a
 * Secret's values (until step A6 seals them): its [toString] carries the length only.
 */
class IntakeText internal constructor(val value: String) {
    override fun toString(): String = "IntakeText(${value.length} chars)"

    override fun equals(other: Any?): Boolean = other is IntakeText && other.value == value

    override fun hashCode(): Int = value.hashCode()
}

sealed interface TextCheck {
    class Accepted(val text: IntakeText) : TextCheck {
        override fun toString(): String = "Accepted($text)"
    }

    data class Refused(val reason: TextRefusal) : TextCheck
}

/** Which rule of [TextIntake] a text broke; the screen says which, and never quotes the text. */
enum class TextRefusal {
    /** More than [TextIntake.MAX_BYTES] of UTF-8. */
    TOO_LARGE,

    /** Not UTF-8: a malformed byte, or a lone surrogate in a pasted text. Binary data, most likely. */
    NOT_UTF8,

    /** A C0 control character other than tab, line feed and carriage return; a NUL, say. */
    CONTROL_CHARACTER,
}
