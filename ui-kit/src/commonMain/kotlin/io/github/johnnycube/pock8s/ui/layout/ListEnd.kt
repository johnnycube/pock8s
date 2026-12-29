package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The room below the last row of a list in an expanded window. The taskbar that a slow swipe up brings on a tablet floats
 * over the app: Android reports 32 dp for it and draws about 115 dp, so it covered 34 dp of a list above the activity panel
 * (measured on an emulator).
 */
val ListEndRoom: Dp = 48.dp

/**
 * What a list has below its last row, so that the row can be scrolled clear of a floating taskbar: [ListEndRoom] in an
 * expanded window and nothing elsewhere, but never less than [least], the list's own margin. An open [keyboard] stands where
 * the taskbar would, and leaves too few rows to give one of them away.
 */
@Composable
fun listEndRoom(least: Dp = 0.dp, keyboard: WindowInsets = WindowInsets.ime): Dp {
    val density = LocalDensity.current
    // Derived, so that a keyboard sliding in does not compose the list again in each frame.
    val typing by remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    return if (LocalLayoutClass.current == LayoutClass.EXPANDED && !typing) maxOf(least, ListEndRoom) else least
}
