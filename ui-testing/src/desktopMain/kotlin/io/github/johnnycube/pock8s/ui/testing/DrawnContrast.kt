package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.unit.Density

/** WCAG 2.x: text (1.4.3). The app asks it of large text too. */
const val TEXT_CONTRAST: Double = 4.5

/** WCAG 2.x: a mark that carries meaning without a word (1.4.11). */
const val MARK_CONTRAST: Double = 3.0

/** The WCAG contrast of two opaque colours, from 1 to 21. */
fun contrastOf(a: Color, b: Color): Double {
    val la = a.luminance().toDouble()
    val lb = b.luminance().toDouble()
    return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
}

/**
 * Draws [content] three times as large, as a phone does. At density 1 the strokes of small text are thinner than a pixel
 * and never reach their own colour, so [drawnContrast] would measure the smoothing and not the ink.
 */
@Composable
fun AtPhoneDensity(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY, LocalDensity.current.fontScale), content = content)

const val PHONE_DENSITY: Float = 3f

/**
 * The contrast of what is drawn in the columns [columns] and rows [rows] of this image: its ground, the colour of most
 * pixels, against the pixel that stands out most. For a line of text this is its ink on what lies under it, whatever
 * tokens, tints and transparency made them. Needs [AtPhoneDensity].
 *
 * It is one ink on one ground. Of a line with two inks it is the stronger one, and a tint under a part of the line, as
 * under an escaped character, is not the ground it measures against. `Pock8sColorsContrastTest` has the pairs for those.
 */
fun PixelMap.drawnContrast(columns: Iterable<Int> = 0 until width, rows: Iterable<Int> = 0 until height): Double {
    val counts = HashMap<Color, Int>()
    for (x in columns) for (y in rows) counts.merge(this[x, y], 1, Int::plus)
    val ground = counts.maxBy { it.value }.key
    return counts.keys.maxOf { contrastOf(it, ground) }
}

@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteraction.drawnContrast(): Double = captureToImage().toPixelMap().drawnContrast()

/** Each text inside the node [ancestor] matches, as far as it is on screen, with its contrast as drawn: the lowest where it stands twice. */
fun SemanticsNodeInteractionsProvider.drawnTextContrasts(ancestor: SemanticsMatcher): Map<String, Double> {
    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and hasAnyAncestor(ancestor), useUnmergedTree = true)
    return buildMap {
        texts.fetchSemanticsNodes().forEachIndexed { index, node ->
            val shown = node.boundsInRoot
            val text = node.config[SemanticsProperties.Text].joinToString { it.text }
            if (text.isBlank() || shown.width < 1f || shown.height < 1f) return@forEachIndexed
            merge(text, texts[index].drawnContrast(), ::minOf)
        }
    }
}
