package io.github.johnnycube.pock8s.ui.chips

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.RippleThemeConfiguration
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * The app's press and focus marks for a control that is cut to [shape]: the ring that shows the keyboard's focus follows
 * the control's own edge. Any other clickable has the theme's ring (`Pock8sTheme`) without asking for it.
 */
@Composable
fun shapedIndication(shape: Shape): IndicationNodeFactory = remember(shape) { ripple(focusRingShape = shape) }

/**
 * For a control of Material's whose own edge is as wide as the ring and is drawn over it: the ring stands inside the edge,
 * so a selected chip shows both.
 */
@Composable
internal fun FocusRingInsideEdge(inside: Boolean, content: @Composable () -> Unit) {
    val theirs = LocalRippleThemeConfiguration.current
    CompositionLocalProvider(LocalRippleThemeConfiguration provides if (inside) InsideEdge else theirs, content = content)
}

private val InsideEdge = RippleThemeConfiguration(
    RippleThemeConfiguration.Focus.InsetRing(
        outerStrokeInset = 3.dp,
        outerStrokeWidth = 2.dp,
        innerStrokeInset = 2.dp,
        innerStrokeWidth = 1.dp,
    ),
)
