package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.activity.STALE_CONTENT_TAG
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import kotlin.math.abs
import kotlin.math.round
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How much of their colour rows keep while others load in their place (`StaleContent`). */
const val FADED: Float = 0.38f

/**
 * What words in faded rows have, from the state Unknown or Suspended in light to ink in dark, rounded to one
 * decimal. The accessibility page and the spec name these two numbers.
 */
private val FADED_CONTRAST: ClosedFloatingPointRange<Double> = 1.7..3.2

/**
 * The one place where words the app shows are below [TEXT_CONTRAST] on purpose: rows that are about to be replaced
 * (`StaleContent`). Full ink would let them pass for the current data, those of another namespace above all. They may be
 * faint because nobody needs to read or use them, and that is what this checks, on what is drawn and told:
 *
 * - The rows inside [within] are faded to [FADED], no more and no less, and their words stay within [FADED_CONTRAST]: those
 *   on screen as drawn, and every ink a row may have.
 * - The activity bar runs over them, with [MARK_CONTRAST] against what is above it, below it and beside its segment.
 * - A screen reader hears [description], politely and from one element, and finds nothing of the rows.
 * - The Tab key reaches other controls of the screen and nothing in the rows, and nothing in them can be clicked.
 *
 * Needs [Themed] with [theme], and [AtPhoneDensity].
 */
@OptIn(ExperimentalTestApi::class)
fun DesktopComposeUiTest.assertFadedWhileLoading(theme: ScreenshotTheme, within: SemanticsMatcher, description: String) {
    val colors = Pock8sColors.of(theme.variant)
    val drawn = drawnTextContrasts(within)
    val strongest = drawn.values.maxOrNull() ?: error("$theme: no text found")
    val faded = colors.fadedContrast(colors.text)
    assertTrue(abs(strongest - faded) < 0.1, "$theme: the rows have $strongest:1, faded ink has $faded:1")
    val inks = HealthState.entries.associate { it.name to colors.fadedContrast(colors.status(it)) } +
        mapOf("ink" to faded, "muted ink" to colors.fadedContrast(colors.textMuted))
    val outside = (drawn + inks).filterValues { round(it * 10) / 10 !in FADED_CONTRAST }
    assertTrue(outside.isEmpty(), "$theme: not within $FADED_CONTRAST: $outside")

    assertBarStandsOut(theme, colors)

    val told = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(description))).fetchSemanticsNodes()
    assertEquals(1, told.size, "$theme: elements that say '$description'")
    val rows = told.single()
    assertEquals(STALE_CONTENT_TAG, rows.config.getOrNull(SemanticsProperties.TestTag))
    assertEquals(ProgressBarRangeInfo.Indeterminate, rows.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo))
    assertEquals(LiveRegionMode.Polite, rows.config.getOrNull(SemanticsProperties.LiveRegion), "$theme: '$description' is not announced")
    // The merged tree is what a screen reader has: no row, no name and no action of one is in it.
    assertEquals(0, rows.children.size, "$theme: a screen reader finds the faded rows")

    var elsewhere = false
    repeat(TABS) {
        onRoot().performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        val inRows = onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(STALE_CONTENT_TAG)), useUnmergedTree = true)
        assertEquals(0, inRows.fetchSemanticsNodes().size, "$theme: Tab reached a faded row")
        elsewhere = elsewhere || onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty()
    }
    assertTrue(elsewhere, "$theme: Tab reached nothing at all, so this proves nothing")
}

private fun Pock8sColors.fadedContrast(ink: Color): Double = contrastOf(ink.copy(alpha = FADED).compositeOver(canvas), canvas)

@OptIn(ExperimentalTestApi::class)
private fun DesktopComposeUiTest.assertBarStandsOut(theme: ScreenshotTheme, colors: Pock8sColors) {
    val bar = onNodeWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNode().boundsInRoot
    val rows = onNodeWithTag(STALE_CONTENT_TAG).fetchSemanticsNode().boundsInRoot
    assertEquals(rows.left to rows.right, bar.left to bar.right, "$theme: the bar is as wide as the rows")
    assertTrue(abs(rows.top - bar.top) <= PHONE_DENSITY, "$theme: the bar is at ${bar.top}, the rows start at ${rows.top}")
    val pixels = onRoot().captureToImage().toPixelMap()
    val columns = bar.left.toInt() until bar.right.toInt()
    val line = columns.map { pixels[it, bar.center.y.toInt()] }
    assertTrue(line.count { it == colors.accent } > line.size / 4, "$theme: no segment of the bar is drawn")
    val grounds = mapOf(
        "above it" to pixels.ground(columns, bar.top.toInt() - 2),
        "below it" to pixels.ground(columns, bar.bottom.toInt() + 2),
        "beside its segment" to line.first(),
    )
    grounds.forEach { (where, ground) ->
        val ratio = contrastOf(colors.accent, ground)
        assertTrue(ratio >= MARK_CONTRAST, "$theme: the bar has $ratio:1 against what is $where")
    }
}

/** The colour of most pixels of the row [y]. */
private fun PixelMap.ground(columns: IntRange, y: Int): Color = columns.groupingBy { this[it, y] }.eachCount().maxBy { it.value }.key

/** More than any of the screens has controls beside its rows. */
private const val TABS = 25
