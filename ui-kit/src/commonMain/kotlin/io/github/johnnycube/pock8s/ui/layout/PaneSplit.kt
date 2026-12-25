package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * How a list and the object open beside it share the width of an expanded window. The list has its share, and more where
 * its table needs more for the columns it must show and the detail still keeps [DetailLeast]. Where that is not enough the
 * list keeps its share and draws a phone's rows.
 *
 * What the table needs depends on its columns and the font size and never on a value in it, so values that arrive move
 * nothing.
 */
object PaneSplit {
    /** What a detail can be read at. */
    val DetailLeast: Dp = 360.dp

    /** The line between the two. */
    val Divider: Dp = 1.dp

    /** The list's width of [total]: [share] is its part of it, [need] what its table takes, null for none. */
    fun listWidth(total: Dp, share: Float, need: Dp?): Dp {
        val byShare = (total - Divider) * share
        val whole = need?.let { ceil(it.value).dp } ?: return byShare
        return if (whole > byShare && whole <= total - Divider - DetailLeast) whole else byShare
    }

    /** [listWidth] in whole pixels. Never less than the need: a table that lacks half a pixel gives way to rows. */
    fun listPixels(density: Density, total: Int, share: Float, need: Dp?): Int = with(density) {
        val width = listWidth(total.toDp(), share, need)
        if (width > listWidth(total.toDp(), share, null)) ceil(width.toPx() - ROUNDING).toInt() else width.toPx().roundToInt()
    }

    private const val ROUNDING = 0.01f
}

/** What a list asks of the shell, which divides the window between the list and the detail beside it. */
@Stable
class PaneWish {
    /** What the table of the list needs for its columns; null where it has none. */
    var listLeast: Dp? by mutableStateOf(null)
}

/** Null where the shell does not divide the window: a list alone, or a test. */
val LocalPaneWish = staticCompositionLocalOf<PaneWish?> { null }
