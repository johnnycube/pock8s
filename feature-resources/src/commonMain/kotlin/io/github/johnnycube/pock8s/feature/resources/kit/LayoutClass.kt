// Stand-in until the design system lands in ui-kit: moves to ui-kit (LayoutClass, LocalLayoutClass).
package io.github.johnnycube.pock8s.feature.resources.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Window size class of the spec, section "Adaptive layout". The layout follows the window, not the device, so split
 * screen, foldables and desktop windows behave alike.
 */
internal enum class LayoutClass {
    COMPACT,
    MEDIUM,
    EXPANDED,
    ;

    companion object {
        /** Material breakpoints: below 600dp compact, below 840dp medium. */
        fun forWidth(width: Dp): LayoutClass = when {
            width < 600.dp -> COMPACT
            width < 840.dp -> MEDIUM
            else -> EXPANDED
        }
    }
}

/** Set by the shell. Null means "derive from the window", which keeps screens usable before the shell provides it. */
internal val LocalLayoutClass: ProvidableCompositionLocal<LayoutClass?> = staticCompositionLocalOf { null }

/** The one call screens make, so switching to the ui-kit version changes this function only. */
@Composable
internal fun currentLayoutClass(): LayoutClass {
    LocalLayoutClass.current?.let { return it }
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    return LayoutClass.forWidth(width)
}
