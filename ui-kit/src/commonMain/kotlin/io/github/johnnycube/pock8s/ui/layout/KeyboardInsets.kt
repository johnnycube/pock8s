package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/**
 * Pads the bottom by the part of the [keyboard] that covers the screen, or the bar, it is set on. The app is edge to edge, and on a phone the screen
 * sits above the context dock, so the keyboard covers the dock first: the distance from the screen's bottom to the
 * window's counts as consumed, and only what reaches higher pads the screen. Padded by the whole keyboard, the screen
 * ended a dock's height above it (seen on a device: about 400 px blank above the keyboard on the apply screen).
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

/**
 * The [keyboard] is open in a window so low ([lowWindow]) that it leaves a few lines: while the user types in a field of the
 * screen, what only names the screen gives its place to them.
 */
@Composable
fun typingInLittleHeight(keyboard: WindowInsets = WindowInsets.ime): Boolean {
    val density = LocalDensity.current
    // Derived, so that a keyboard sliding in does not compose the screen again in each frame.
    val open by remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    return lowWindow() && open
}

/**
 * Runs [show] for a field that has the focus: at once, and again each time the software keyboard has opened over it, but not
 * when an open one changes its height. [bottom] is the keyboard's inset, read from snapshot state. Never returns.
 */
internal suspend fun onKeyboardOpenings(bottom: () -> Int, show: suspend () -> Unit) {
    var shownFor: Boolean? = null
    snapshotFlow(bottom).collectLatest { height ->
        val open = height > 0
        // Closed again: the next opening counts.
        if (!open && shownFor != null) shownFor = false
        if (shownFor == open) return@collectLatest
        // It slides in, a new inset in each frame: only where it stops counts.
        repeat(SETTLED_FRAMES) { withFrameNanos { } }
        show()
        shownFor = open
    }
}

/** Frames without a new inset after which the keyboard is taken to have stopped. */
private const val SETTLED_FRAMES = 3
