package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.johnnycube.pock8s.terminal.TerminalPalette
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Text in the terminal is readable on the ground the program gave it, whatever pair of colours that is. */
class TerminalContrastTest {
    private val themes = mapOf(
        "dark" to Pock8sColors.Dark,
        "true black" to Pock8sColors.TrueBlack,
        "light" to Pock8sColors.Light,
    ).mapValues { (_, theme) -> TerminalColors.of(theme.text, theme.canvas, theme.accent) }
    private val dark = themes.getValue("dark")
    private val light = themes.getValue("light")

    @Test
    fun everyBasicColourHasFourAndAHalfOnItsCanvas() = themes.forEach { (name, colors) ->
        colors.basic.forEachIndexed { index, color ->
            assertReadable(readable(color, colors.background), colors.background, "$index in $name")
            assertReadable(readable(dimmed(color, colors.background), colors.background), colors.background, "dim $index in $name")
        }
    }

    @Test
    fun everyOneOfThe256ColoursHasFourAndAHalfOnItsCanvas() = themes.forEach { (name, colors) ->
        for (index in 16..255) {
            val color = Color(0xFF000000 or TerminalPalette.rgb(index).toLong())
            assertReadable(readable(color, colors.background), colors.background, "$index in $name")
        }
    }

    @Test
    fun aColourThatIsReadableIsNotChanged() {
        assertEquals(dark.basic[RED], readable(dark.basic[RED], dark.background))
        assertEquals(light.foreground, readable(light.foreground, light.background))
    }

    @Test
    fun theHueIsKept() = themes.forEach { (name, colors) ->
        colors.basic.forEachIndexed { index, color ->
            val before = hue(color) ?: return@forEachIndexed
            val after = hue(readable(color, colors.background))
            if (after != null) assertTrue(abs(before - after) <= 2f, "$index in $name: $before became $after")
        }
    }

    @Test
    fun whiteOnRedInTheLightThemeIsLighterThanTheRed() {
        val red = light.basic[RED]
        val text = readable(light.basic[WHITE], red)
        assertTrue(text.luminance() > red.luminance())
        assertReadable(text, red, "white on red")
    }

    @Test
    fun blackOnGreenStaysBlack() = assertEquals(Color.Black, readable(Color.Black, dark.basic[GREEN]))

    @Test
    fun aTextInTheColourOfItsGroundBecomesReadable() = themes.forEach { (name, colors) ->
        assertReadable(readable(colors.background, colors.background), colors.background, name)
    }

    @Test
    fun dimmedDefaultTextIsBelowTheUndimmedAndAboveTheFloor() = themes.forEach { (name, colors) ->
        val dim = dimmed(colors.foreground, colors.background)
        val drawn = contrast(dim, colors.background)
        assertTrue(drawn > 4.5 && drawn < contrast(colors.foreground, colors.background), "$name: $drawn")
        assertEquals(dim, readable(dim, colors.background), "$name needs no floor")
    }

    @Test
    fun brightBlackInDarkNeedsNoFloor() = listOf("dark", "true black").forEach { name ->
        val colors = themes.getValue(name)
        assertReadable(colors.basic[BRIGHT_BLACK], colors.background, name)
    }

    @Test
    fun boxDrawingAndBlocksAreDrawings() =
        listOf(0x2500, 0x2502, 0x2588, 0x2593, 0x259F, 0xE0A0, 0xE0B0, 0xE0D7).forEach { assertTrue(isDrawing(it), it.toString(16)) }

    @Test
    fun lettersAreNot() =
        listOf('A'.code, '|'.code, ' '.code, 0xE9, 0x24FF, 0x25A0, 0xE09F, 0xE0D8, 0x1F600).forEach {
            assertFalse(isDrawing(it), it.toString(16))
        }

    @Test
    fun anyPairReachesTheFloor() {
        val texts = listOf(Color.Black, Color.White, Color(0xFF808080))
        for (red in 0..255 step 8) {
            for (green in 0..255 step 8) {
                for (blue in 0..255 step 8) {
                    val ground = Color(red, green, blue)
                    for (text in texts) {
                        val drawn = readable(text, ground)
                        // The message is built only for a colour that falls short: there are many thousands.
                        if (contrast(drawn, ground) < 4.5) assertReadable(drawn, ground, "$text on $ground")
                    }
                }
            }
        }
    }

    @Test
    fun theCacheHoldsNoMoreThanItsLimitAndAnswersTheSame() {
        repeat(3) {
            for (value in 0 until 2_000) {
                val color = Color(0xFF000000 or value.toLong())
                assertEquals(readable(color, dark.background), dark.drawn(color, dark.background, dim = false))
                assertTrue(dark.remembered <= 512)
            }
        }
        assertEquals(
            readable(dimmed(dark.basic[RED], dark.background), dark.background),
            dark.drawn(dark.basic[RED], dark.background, dim = true),
        )
    }

    private fun assertReadable(text: Color, ground: Color, what: String) {
        val ratio = contrast(text, ground)
        assertTrue(ratio >= 4.5, "$what: $ratio")
    }

    /** WCAG 2.x, computed here and not taken from the code under test. */
    private fun contrast(a: Color, b: Color): Double {
        val first = a.luminance().toDouble()
        val second = b.luminance().toDouble()
        return (max(first, second) + 0.05) / (min(first, second) + 0.05)
    }

    /** In degrees; null for a grey, or one so near that eight bits hold no hue. */
    private fun hue(color: Color): Float? {
        val high = maxOf(color.red, color.green, color.blue)
        val spread = high - minOf(color.red, color.green, color.blue)
        if (spread < 0.15f) return null
        val sector = when (high) {
            color.red -> (color.green - color.blue) / spread
            color.green -> 2 + (color.blue - color.red) / spread
            else -> 4 + (color.red - color.green) / spread
        }
        return (sector * 60 + 360) % 360
    }

    private companion object {
        const val RED = 1
        const val GREEN = 2
        const val WHITE = 7
        const val BRIGHT_BLACK = 8
    }
}
