package io.github.johnnycube.pock8s.feature.detail.reveal

import io.github.johnnycube.pock8s.domain.model.RevealedValue
import io.github.johnnycube.pock8s.ui.clipboard.SECRET_COPY_LIMIT
import io.github.johnnycube.pock8s.ui.clipboard.pasteSafe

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
     * The value as copied holds characters every other copy cleans ([pasteSafe]: control characters, CR LF); a value's
     * copy keeps them, and the screen says so before the tap.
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
            val bytes = value.bytes() ?: return null
            val decoded = value.utf8()
            val binary = decoded == null && value.encoding == RevealedValue.Encoding.BASE64
            val asStored = asStored(value, base64, decoded)
            val drawn = drawn(value, asStored, decoded) ?: return null
            return RevealedText(
                head(drawn),
                bytes.size,
                binary,
                base64 = asStored && !binary,
                cut = drawn.length > ON_SCREEN,
                length = drawn.length,
                copyable = drawn.length <= SECRET_COPY_LIMIT,
                controls = pasteSafe(drawn) != drawn,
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

        private fun head(text: String): String {
            if (text.length <= ON_SCREEN) return text
            val end = if (text[ON_SCREEN - 1].isHighSurrogate()) ON_SCREEN - 1 else ON_SCREEN
            return text.substring(0, end)
        }
    }
}
