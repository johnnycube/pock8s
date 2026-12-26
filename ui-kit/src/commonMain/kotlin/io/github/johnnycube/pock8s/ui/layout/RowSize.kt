package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.theme.Dimensions

/**
 * Whether the user chose large rows and keys in the app's settings: then every row and key that takes a tap is at least
 * [Dimensions.MinTouchTarget] high. Provided at the app's root; false is the default, Compact.
 */
val LocalLargeRows = staticCompositionLocalOf { false }

/**
 * The height of a dense row of text that takes a tap: its lines with [vertical] above and below, or at least a whole touch
 * target with the lines in its middle ([LocalLargeRows]). [compact] is the least height without large rows, for rows with no
 * space between them. After the clickable, so that all of it takes the tap.
 */
@Composable
fun Modifier.denseRow(vertical: Dp, compact: Dp = 0.dp): Modifier =
    compactByChoice().heightIn(min = if (LocalLargeRows.current) Dimensions.MinTouchTarget else compact)
        .wrapContentHeight(Alignment.CenterVertically)
        .padding(vertical = vertical)

/**
 * Marks what is smaller than a touch target until the user chooses large rows and keys. A test asks a whole touch target of every
 * control without this mark.
 */
@Composable
fun Modifier.compactByChoice(): Modifier = if (LocalLargeRows.current) this else semantics { this[CompactByChoice] = Unit }

val CompactByChoice = SemanticsPropertyKey<Unit>("CompactByChoice")
