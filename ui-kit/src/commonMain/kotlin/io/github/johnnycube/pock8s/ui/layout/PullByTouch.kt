package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * For the content of a pull to refresh: only what a finger scrolls past the top is a pull. A screen reader and a mouse wheel
 * scroll without one, and nothing ends such a "pull", so its indicator stayed over the first rows and was a stop of its own.
 */
@Composable
fun Modifier.pullByTouchOnly(): Modifier {
    val touch = remember { PullByTouch() }
    return nestedScroll(touch).pointerInput(touch) {
        awaitPointerEventScope {
            while (true) touch.held = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
        }
    }
}

private class PullByTouch : NestedScrollConnection {
    var held = false

    /** Taken here, what the content left over does not reach the pull around it. */
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (held) Offset.Zero else available
}
