package io.github.johnnycube.pock8s.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The pairs of tokens listed in [pairs] keep their WCAG 2.x contrast in every theme: 4.5:1 for text, 3:1 for the edge of
 * a control, a glyph, a selection mark (1.4.3, 1.4.11). A token that drifts below its threshold fails here, before any
 * golden is looked at. Translucent tokens are measured composited over the ground they are drawn on, as Skia draws them.
 *
 * The list is kept by hand: a new pair on a screen is measured once it is added. Not in it, because they fall short, are
 * the hint on a hold-to-confirm button, a Home row of a cluster that did not answer and the stripes of the production
 * band; the site's accessibility page lists them as known gaps. The focus ring is measured as drawn (FocusRingTest). Disabled controls are exempt (1.4.3).
 */
class Pock8sColorsContrastTest {
    private val themes = mapOf("dark" to Pock8sColors.Dark, "true black" to Pock8sColors.TrueBlack, "light" to Pock8sColors.Light)

    @Test
    fun everyTokenPairKeepsItsThreshold() {
        val failures = themes.flatMap { (theme, colors) -> pairs(colors).mapNotNull { it.failure(theme) } }
        if (failures.isNotEmpty()) fail("Token pairs below their threshold:\n" + failures.joinToString("\n"))
    }

    /** Proves the measure: black on white is 21:1, a colour on itself 1:1, and mid grey on white about 4:1. */
    @Test
    fun theMeasureIsWcagContrast() {
        assertEquals(21.0, contrast(Color.Black, Color.White), 0.01)
        assertEquals(1.0, contrast(Color(0xFF7A7A7A), Color(0xFF7A7A7A)), 0.001)
        assertEquals(3.95, contrast(Color(0xFF808080), Color.White), 0.01)
        assertTrue(TokenPair("x", Color(0xFF808080), Color.White, TEXT).failure("test") != null)
    }

    /** Blue is the app's own hue and never a message, least of all "in progress". */
    @Test
    fun theAccentIsNoStatus() = themes.forEach { (theme, colors) ->
        HealthState.entries.forEach { assertNotEquals(colors.accent, colors.status(it), "$theme: accent and $it") }
    }

    @Test
    fun theAccentIsNoEnvironment() = themes.forEach { (theme, colors) ->
        Environment.entries.forEach { assertNotEquals(colors.accent, colors.environment(it), "$theme: accent and $it") }
    }

    private fun pairs(c: Pock8sColors): List<TokenPair> = buildList {
        val grounds = mapOf("canvas" to c.canvas, "surface" to c.surface, "raised" to c.raised)
        grounds.forEach { (name, ground) ->
            add(TokenPair("text on $name", c.text, ground, TEXT))
            add(TokenPair("muted text on $name", c.textMuted, ground, TEXT))
            add(TokenPair("control edge (outline) on $name", c.outline, ground, UI))
            // As text the accent is only a line number in the open block (below); elsewhere it is a mark.
            add(TokenPair("accent mark (selected edge, bar) on $name", c.accent, ground, UI))
            HealthState.entries.forEach { add(TokenPair("$it as text on $name", c.status(it), ground, TEXT)) }
            // An environment is a swatch beside its name; as text it is only the countdown in the context chip (below).
            Environment.entries.forEach { add(TokenPair("$it swatch on $name", c.environment(it), ground, UI)) }
            val selected = c.selected.compositeOver(ground)
            add(TokenPair("text on a selected row or tile over $name", c.text, selected, TEXT))
            add(TokenPair("muted text on a selected row or tile over $name", c.textMuted, selected, TEXT))
            add(TokenPair("bar, or edge of a control, on a selected row or tile over $name", c.accent, selected, UI))
            Environment.entries.forEach { add(TokenPair("$it swatch on a selected row over $name", c.environment(it), selected, UI)) }
            // The word of a status on a selected row is ink (TwoLineRow), so its colour there is a glyph.
            HealthState.entries.forEach { add(TokenPair("$it glyph on a selected row over $name", c.status(it), selected, UI)) }
            val chip = c.selectedChip.compositeOver(ground)
            add(TokenPair("text on a selected chip over $name", c.text, chip, TEXT))
            add(TokenPair("accent edge of a selected chip over $name", c.accent, chip, UI))
            add(TokenPair("text on the escape tint over $name", c.text, c.escapeBackground.compositeOver(ground), TEXT))
            add(TokenPair("text on a filter match over $name", c.text, c.matchTint.compositeOver(ground), TEXT))
            // The tag of a log source: in a line, in the source list and on a chip, selected or not.
            mapOf("" to ground, "a selected chip over " to chip).forEach { (on, below) ->
                repeat(SOURCES) { index ->
                    val tint = c.sourceTint(index).compositeOver(below)
                    add(TokenPair("tag of source $index on $on$name", c.text, tint, TEXT))
                    add(TokenPair("bar of source $index on $on$name", c.source(index), tint, UI))
                }
            }
        }
        // YAML and diffs lie on the canvas or the surface. Their tokens are ink or muted ink (YamlTokenColoursTest).
        mapOf("canvas" to c.canvas, "surface" to c.surface).forEach { (name, ground) ->
            mapOf(
                "a removed line or an error" to c.lineTint(HealthState.FAILED),
                "an added line" to c.lineTint(HealthState.HEALTHY),
                "a line with a warning" to c.lineTint(HealthState.WARNING),
                "an edited line" to c.editedLineTint,
            ).forEach { (line, tint) ->
                add(TokenPair("text on $line over $name", c.text, tint.compositeOver(ground), TEXT))
                add(TokenPair("muted text on $line over $name", c.textMuted, tint.compositeOver(ground), TEXT))
            }
        }
        add(TokenPair("number of an edited line in the open block", c.accent, c.raised, TEXT))
        Environment.entries.forEach { add(TokenPair("countdown of the write window, $it", c.environment(it), c.raised, TEXT)) }
        add(TokenPair("label on a filled button", c.onAccent, c.accent, TEXT))
        add(TokenPair("label on the failed fill", c.onFailed, c.status(HealthState.FAILED), TEXT))
    }

    private data class TokenPair(val name: String, val foreground: Color, val background: Color, val needed: Double) {
        fun failure(theme: String): String? {
            val ratio = contrast(foreground, background)
            return if (ratio >= needed) null else "  $theme: $name is ${format(ratio)}:1, needs $needed:1"
        }
    }

    private companion object {
        const val TEXT = 4.5
        const val UI = 3.0
        const val SOURCES = 8

        fun contrast(a: Color, b: Color): Double {
            val la = a.luminance().toDouble()
            val lb = b.luminance().toDouble()
            return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
        }

        fun format(value: Double): String = ((value * 100).toInt() / 100.0).toString()
    }
}
