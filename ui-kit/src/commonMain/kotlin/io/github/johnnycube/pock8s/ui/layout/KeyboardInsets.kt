package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import kotlin.math.roundToInt

/**
 * Pads the bottom by the part of the [keyboard] that covers the screen, or the bar, it is set on. The app is edge to edge, and on a phone the screen
 * sits above the context dock, so the keyboard covers the dock first: the distance from the screen's bottom to the
 * window's counts as consumed, and only what reaches higher pads the screen. Padded by the whole keyboard, the screen
 * ended a dock's height above it (third device walk, S9: about 400 px blank above the keyboard on the apply screen).
 * [keyboard] is the platform's by default; a test hands in its own.
 */
@Composable
fun Modifier.aboveKeyboard(keyboard: WindowInsets = WindowInsets.ime): Modifier {
    val window = LocalWindowInfo.current.containerSize.height
    val density = LocalDensity.current
    var below by remember { mutableIntStateOf(0) }
    return onGloballyPositioned { below = (window - it.boundsInWindow().bottom).roundToInt().coerceAtLeast(0) }
        .consumeWindowInsets(PaddingValues(bottom = with(density) { below.toDp() }))
        .windowInsetsPadding(keyboard)
}

/** Whether the [keyboard] is open: it covers part of the window. */
@Composable
fun keyboardOpen(keyboard: WindowInsets = WindowInsets.ime): Boolean = keyboard.getBottom(LocalDensity.current) > 0
