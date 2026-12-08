package io.github.johnnycube.pock8s.terminal

import kotlin.jvm.JvmInline

/**
 * A colour as SGR sets it: the default colour, one of the 256 indexed colours, or a 24-bit RGB value. The renderer maps
 * the default and the first 16 indexed colours through its theme; [TerminalPalette] has the other 240.
 */
@JvmInline
value class TerminalColor internal constructor(internal val bits: Int) {
    val isDefault: Boolean get() = bits == 0
    val isIndexed: Boolean get() = bits ushr 24 == KIND_INDEXED

    /** 0 to 255 for an indexed colour. */
    val index: Int get() = bits and 0xFF
    val isRgb: Boolean get() = bits ushr 24 == KIND_RGB

    /** 0xRRGGBB for an RGB colour. */
    val rgb: Int get() = bits and 0xFFFFFF

    override fun toString(): String = when {
        isDefault -> "default"
        isIndexed -> "indexed($index)"
        else -> "rgb(#${rgb.toString(16).padStart(6, '0')})"
    }

    companion object {
        internal const val KIND_INDEXED = 1
        internal const val KIND_RGB = 2

        val Default: TerminalColor = TerminalColor(0)

        fun indexed(index: Int): TerminalColor = TerminalColor((KIND_INDEXED shl 24) or (index and 0xFF))

        fun rgb(red: Int, green: Int, blue: Int): TerminalColor =
            TerminalColor((KIND_RGB shl 24) or ((red and 0xFF) shl 16) or ((green and 0xFF) shl 8) or (blue and 0xFF))
    }
}

/**
 * The look of one cell, packed into a [Long] so a line stores its styles in one `LongArray` and printing a character
 * allocates nothing: bits 0 to 25 hold the foreground ([TerminalColor] bits), 26 to 51 the background, 52 to 63 the
 * flags.
 */
@JvmInline
value class CellStyle(val bits: Long) {
    val foreground: TerminalColor get() = TerminalColor((bits and COLOR_MASK).toInt())
    val background: TerminalColor get() = TerminalColor(((bits ushr BG_SHIFT) and COLOR_MASK).toInt())
    val isBold: Boolean get() = has(BOLD)
    val isDim: Boolean get() = has(DIM)
    val isItalic: Boolean get() = has(ITALIC)
    val isUnderline: Boolean get() = has(UNDERLINE)
    val isBlink: Boolean get() = has(BLINK)
    val isInverse: Boolean get() = has(INVERSE)

    /** SGR 8: the renderer draws the cell's background only. */
    val isInvisible: Boolean get() = has(INVISIBLE)
    val isStrikethrough: Boolean get() = has(STRIKE)

    /** The first cell of a character two cells wide. */
    val isWide: Boolean get() = has(WIDE)

    /** The second cell of a wide character. The renderer skips it; the wide character draws over it. */
    val isWideContinuation: Boolean get() = has(WIDE_TAIL)

    internal fun has(flag: Long): Boolean = bits and flag != 0L

    internal fun with(flag: Long, on: Boolean): CellStyle = CellStyle(if (on) bits or flag else bits and flag.inv())

    internal fun withForeground(color: TerminalColor): CellStyle =
        CellStyle((bits and COLOR_MASK.inv()) or (color.bits.toLong() and COLOR_MASK))

    internal fun withBackground(color: TerminalColor): CellStyle =
        CellStyle((bits and (COLOR_MASK shl BG_SHIFT).inv()) or ((color.bits.toLong() and COLOR_MASK) shl BG_SHIFT))

    override fun toString(): String = buildList {
        if (!foreground.isDefault) add("fg=$foreground")
        if (!background.isDefault) add("bg=$background")
        if (isBold) add("bold")
        if (isDim) add("dim")
        if (isItalic) add("italic")
        if (isUnderline) add("underline")
        if (isBlink) add("blink")
        if (isInverse) add("inverse")
        if (isInvisible) add("invisible")
        if (isStrikethrough) add("strike")
        if (isWide) add("wide")
        if (isWideContinuation) add("wide-tail")
    }.joinToString(prefix = "CellStyle(", postfix = ")")

    companion object {
        val Default: CellStyle = CellStyle(0L)

        private const val COLOR_MASK = 0x3FFFFFFL
        private const val BG_SHIFT = 26
        internal const val BOLD = 1L shl 52
        internal const val DIM = 1L shl 53
        internal const val ITALIC = 1L shl 54
        internal const val UNDERLINE = 1L shl 55
        internal const val BLINK = 1L shl 56
        internal const val INVERSE = 1L shl 57
        internal const val INVISIBLE = 1L shl 58
        internal const val STRIKE = 1L shl 59
        internal const val WIDE = 1L shl 60
        internal const val WIDE_TAIL = 1L shl 61

        /**
         * The blank a line got at its end when a wide character did not fit and wrapped to the next line. Not shown
         * as a flag: reflow drops the cell, because it is padding, not output.
         */
        internal const val WRAP_PAD = 1L shl 62

        /** Flags that describe the cell's place in a wide character, never part of the pen. */
        internal const val LAYOUT_FLAGS = WIDE or WIDE_TAIL or WRAP_PAD

        /** Erasing fills with the background of the pen only, as xterm does (background colour erase). */
        internal fun erase(pen: CellStyle): CellStyle = CellStyle(pen.bits and (COLOR_MASK shl BG_SHIFT))
    }
}

/** The xterm values of the 256 indexed colours. A theme overrides the first 16. */
object TerminalPalette {
    private val base16 = intArrayOf(
        0x000000, 0xCD0000, 0x00CD00, 0xCDCD00, 0x0000EE, 0xCD00CD, 0x00CDCD, 0xE5E5E5,
        0x7F7F7F, 0xFF0000, 0x00FF00, 0xFFFF00, 0x5C5CFF, 0xFF00FF, 0x00FFFF, 0xFFFFFF,
    )

    /** 0xRRGGBB of an indexed colour, 0 to 255. */
    fun rgb(index: Int): Int {
        require(index in 0..255) { "index $index is not 0 to 255" }
        return when {
            index < 16 -> base16[index]
            index < 232 -> {
                val cube = index - 16
                val steps = intArrayOf(0, 0x5F, 0x87, 0xAF, 0xD7, 0xFF)
                (steps[cube / 36] shl 16) or (steps[(cube / 6) % 6] shl 8) or steps[cube % 6]
            }
            else -> {
                val gray = 8 + (index - 232) * 10
                (gray shl 16) or (gray shl 8) or gray
            }
        }
    }
}
