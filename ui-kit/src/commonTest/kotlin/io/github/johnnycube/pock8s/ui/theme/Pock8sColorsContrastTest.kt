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
 * The list is kept by hand: a new pair on a screen is measured once it is added. The focus ring (FocusRingTest), a
 * hold-to-confirm button while it fills (HoldContrastTest), muted rows and locked actions (HomeContrastTest, ListContrastTest,
 * EventsContrastTest, AccessContrastTest, DetailContrastTest) and the chips of an environment (EnvironmentContrastTest) are
 * measured as drawn. Not in it is what WCAG exempts, controls that take no tap, and one deliberate exception: rows that are
 * about to be replaced are at 38 %, so that they do not pass for the current data. They take no tap and no focus, the
 * activity bar runs over them and a screen reader is told that something loads (`assertFadedWhileLoading`).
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
            // The band of the dock, the rail and the breadcrumb, and the swatch wherever it stands.
            val striped = c.environment(Environment.PRODUCTION)
            mapOf(name to ground, "a selected row over $name" to c.selected.compositeOver(ground)).forEach { (on, below) ->
                add(
                    TokenPair(
                        "production stripes on their ground, on $on",
                        striped,
                        c.hatchGround(Environment.PRODUCTION).compositeOver(below),
                        UI,
                    ),
                )
            }
            // Before and beside the fill of a hold-to-confirm button (HoldContrastTest measures it as drawn).
            mapOf("destructive" to c.status(HealthState.FAILED), "plain" to c.accent).forEach { (kind, fill) ->
                val rest = c.holdGround(fill).compositeOver(ground)
                add(TokenPair("label of a $kind hold on $name", c.text, rest, TEXT))
                add(TokenPair("escape in the label of a $kind hold on $name", c.text, c.escapeBackground.compositeOver(rest), TEXT))
                add(TokenPair("fill of a $kind hold on $name", fill, rest, UI))
            }
            // A row known from a cluster that does not answer.
            val earlier = c.earlier()
            add(TokenPair("ink of an earlier row on $name", earlier.text, ground, TEXT))
            add(TokenPair("small text of an earlier row on $name", earlier.textMuted, ground, TEXT))
            add(TokenPair("ink of a selected earlier row over $name", earlier.text, c.selected.compositeOver(ground), TEXT))
            add(TokenPair("escape in an earlier row on $name", earlier.text, earlier.escapeBackground.compositeOver(ground), TEXT))
            add(TokenPair("selected text on $name", c.text, c.accent.copy(alpha = 0.35f).compositeOver(ground), TEXT))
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
        // The chips an environment is chosen with stand on the canvas (EnvironmentContrastTest holds them to it): in dark, on a
        // surface or a raised ground, the stripes of a selected one would have less than 3:1.
        val chosen = c.selectedChip.compositeOver(c.canvas)
        val hatch = c.hatchGround(Environment.PRODUCTION).compositeOver(chosen)
        add(TokenPair("production stripes on their ground, on a selected chip", c.environment(Environment.PRODUCTION), hatch, UI))
        // The bars that say a read or a write failed.
        val scheme = c.toColorScheme()
        add(TokenPair("text on the ground of an error", scheme.onErrorContainer, scheme.errorContainer, TEXT))
        add(TokenPair("muted text on the ground of an error", c.textMuted, scheme.errorContainer, TEXT))
        // The words of a hold-to-confirm button on its fill, and an escape in them.
        mapOf(c.onFailed to c.status(HealthState.FAILED), c.onAccent to c.accent).forEach { (ink, fill) ->
            val on = c.onSlab(ink)
            add(TokenPair("words on the fill of a hold", on.textMuted, fill, TEXT))
            add(TokenPair("escape on the fill of a hold", on.text, on.escapeBackground.compositeOver(fill), TEXT))
        }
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
