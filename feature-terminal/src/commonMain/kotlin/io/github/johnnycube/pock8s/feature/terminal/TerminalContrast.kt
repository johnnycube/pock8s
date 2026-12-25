package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** WCAG's floor for text. Terminals call it the minimum contrast ratio; Visual Studio Code's has the same default. */
internal const val MINIMUM_CONTRAST: Float = 4.5f

/**
 * [foreground] as text on [background]: unchanged when it already has [ratio] against it, else lighter or darker until it
 * has, in the direction it already differs from the ground; hue and saturation stay. Where that way ends at white or black
 * before [ratio] is reached, the other way is taken: one of the two reaches 4.5 on every ground.
 */
internal fun readable(foreground: Color, background: Color, ratio: Float = MINIMUM_CONTRAST): Color {
    if (contrast(foreground, background) >= ratio) return foreground
    val ground = background.luminance()
    val own = foreground.luminance()
    val lighter = if (own == ground) contrast(Color.White, background) >= ratio else own > ground
    return moved(foreground, background, ratio, lighter)
        ?: moved(foreground, background, ratio, !lighter)
        ?: if (contrast(Color.White, background) >= contrast(Color.Black, background)) Color.White else Color.Black
}

/** The dim attribute (SGR 2): most of the way from the cell's ground to its text. [readable] has the last word on it. */
internal fun dimmed(foreground: Color, background: Color): Color {
    fun between(from: Float, to: Float) = from + (to - from) * DIM
    return Color(
        between(background.red, foreground.red),
        between(background.green, foreground.green),
        between(background.blue, foreground.blue),
    )
}

/**
 * Box drawing, block elements and the Powerline range: frames, bars and the edges of a status line, which keep the colour
 * the program chose, as in xterm.js. A bar next to a ground of the same colour must not show a seam.
 */
internal fun isDrawing(codePoint: Int): Boolean = codePoint in 0x2500..0x259F || codePoint in 0xE0A0..0xE0D7

/** The colour nearest to [color] on the way to white or black that has [ratio] against [background]; null if none has. */
private fun moved(color: Color, background: Color, ratio: Float, lighter: Boolean): Color? {
    val (hue, saturation, lightness) = hsl(color)
    val end = if (lighter) 1f else 0f
    if (contrast(Color.hsl(hue, saturation, end), background) < ratio) return null
    var near = lightness
    var far = end
    repeat(SEARCH_STEPS) {
        val middle = (near + far) / 2
        if (contrast(Color.hsl(hue, saturation, middle), background) >= ratio) far = middle else near = middle
    }
    return Color.hsl(hue, saturation, far)
}

private fun contrast(a: Color, b: Color): Float {
    val first = a.luminance()
    val second = b.luminance()
    return (maxOf(first, second) + 0.05f) / (minOf(first, second) + 0.05f)
}

private fun hsl(color: Color): Triple<Float, Float, Float> {
    val high = maxOf(color.red, color.green, color.blue)
    val low = minOf(color.red, color.green, color.blue)
    val spread = high - low
    val lightness = (high + low) / 2
    if (spread == 0f) return Triple(0f, 0f, lightness)
    val saturation = (spread / (1 - kotlin.math.abs(2 * lightness - 1))).coerceIn(0f, 1f)
    val sector = when (high) {
        color.red -> (color.green - color.blue) / spread
        color.green -> 2 + (color.blue - color.red) / spread
        else -> 4 + (color.red - color.green) / spread
    }
    return Triple((sector * 60 + 360) % 360, saturation, lightness)
}

private const val DIM = 0.7f

/** Half of a half, this often: finer than the 256 steps a channel has. */
private const val SEARCH_STEPS = 12
