package io.github.johnnycube.pock8s.feature.detail.reveal

import io.github.johnnycube.pock8s.domain.model.RevealedValue
import io.github.johnnycube.pock8s.domain.model.revealedUtf8
import io.github.johnnycube.pock8s.ui.clipboard.SECRET_COPY_LIMIT
import io.github.johnnycube.pock8s.ui.clipboard.pasteSafe
import io.github.johnnycube.pock8s.ui.text.UntrustedString

/**
 * How one shown value is drawn (M4-8 design 6.3): a `data` value decoded when its bytes are UTF-8 text without a NUL, else
 * as binary with its base64; `stringData` as text. At most [ON_SCREEN] characters are drawn; the rest is reached only by
 * Copy, which copies the whole value exactly, up to [SECRET_COPY_LIMIT] characters.
 *
 * Made from the value at the moment it is drawn, and null once its reveal ended: nothing of it is kept anywhere else.
 */
internal class RevealedText private constructor(
    /** What is drawn: the start of the value, at most [ON_SCREEN] characters, never cut inside a surrogate pair. */
    val shown: String,
    /** The value's size in bytes, decoded. */
    val bytes: Int,
    /** Not UTF-8 text: drawn as base64. */
    val binary: Boolean,
    /** Drawn as stored (base64) although it is text. */
    val base64: Boolean,
    /** More than [ON_SCREEN] characters: drawn in part. */
    val cut: Boolean,
    /** The length of the whole value as drawn and copied, in characters. */
    val length: Int,
    /** Copy can take it: the whole value as copied is at most [SECRET_COPY_LIMIT] characters. */
    val copyable: Boolean,
    /**
     * The value as copied holds characters every other copy cleans ([pasteSafe]: control characters, CR LF) or that the
     * screen draws as a `‹U+XXXX›` marker ([UntrustedString.hides]: bidi controls, zero-width and other invisible
     * characters, R2 re-review); a value's copy keeps them all, and the screen says so before the tap. A tab, which every
     * copy keeps, is not counted. Every variation selector counts, an emoji's own presentation selector too, which the
     * screen draws as it is: the copy keeps its bytes whatever the glyph looks like, and a pasted password or token with
     * one fails or carries it unseen.
     */
    val controls: Boolean,
) {
    val empty: Boolean get() = bytes == 0

    override fun toString(): String = "RevealedText(hidden)"

    companion object {
        /** 16 KiB of characters on screen at most (design 6.3); a longer value is drawn in part and copied whole. */
        const val ON_SCREEN: Int = 16 * 1024

        /** [value] as the screen draws it, or null once its reveal ended. */
        fun of(value: RevealedValue, base64: Boolean): RevealedText? {
            // Decoded once, for the size and the text, and the decoded bytes overwritten (the value itself stays held).
            val bytes = value.bytes() ?: return null
            val size = bytes.size
            val decoded = revealedUtf8(bytes)
            bytes.fill(0)
            val binary = decoded == null && value.encoding == RevealedValue.Encoding.BASE64
            val asStored = asStored(value, base64, decoded)
            val drawn = drawn(value, asStored, decoded) ?: return null
            return RevealedText(
                head(drawn),
                size,
                binary,
                base64 = asStored && !binary,
                cut = drawn.length > ON_SCREEN,
                length = drawn.length,
                copyable = drawn.length <= SECRET_COPY_LIMIT,
                controls = holdsControls(drawn),
            )
        }

        /** The whole value as Copy puts it on the clipboard: the text, or the base64 of a binary value or one drawn so. */
        fun whole(value: RevealedValue, base64: Boolean): String? {
            val decoded = value.utf8()
            return drawn(value, asStored(value, base64, decoded), decoded)
        }

        /** A `data` value is drawn as stored when it is no text or the user asked for base64. */
        private fun asStored(value: RevealedValue, base64: Boolean, decoded: String?): Boolean =
            value.encoding == RevealedValue.Encoding.BASE64 && (base64 || decoded == null)

        /** Text with a NUL (only `stringData` gets here) is drawn as it is: the renderer shows the NUL as a marker. */
        private fun drawn(value: RevealedValue, asStored: Boolean, decoded: String?): String? =
            if (asStored) value.text() else decoded ?: value.text()

        /**
         * Whether [text] holds a character its copy keeps and that is not plain to see; a tab aside. [UntrustedString.hides],
         * not `hidesAt`: an emoji's presentation selector is invisible bytes in a copied value as well.
         */
        private fun holdsControls(text: String): Boolean {
            var index = 0
            while (index < text.length) {
                val codePoint = text.codePointAt(index)
                if (codePoint != TAB && UntrustedString.hides(codePoint)) return true
                index += if (codePoint > Char.MAX_VALUE.code) 2 else 1
            }
            return false
        }

        private fun String.codePointAt(index: Int): Int {
            val high = this[index]
            if (high.isHighSurrogate() && index + 1 < length && this[index + 1].isLowSurrogate()) {
                return ((high.code - 0xD800) shl 10) + (this[index + 1].code - 0xDC00) + 0x10000
            }
            return high.code
        }

        private const val TAB = 0x09

        private fun head(text: String): String {
            if (text.length <= ON_SCREEN) return text
            val end = if (text[ON_SCREEN - 1].isHighSurrogate()) ON_SCREEN - 1 else ON_SCREEN
            return text.substring(0, end)
        }
    }
}
