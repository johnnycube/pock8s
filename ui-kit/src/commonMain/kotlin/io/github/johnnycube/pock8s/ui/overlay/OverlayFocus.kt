package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.github.johnnycube.pock8s.ui.keys.AskedFocus
import io.github.johnnycube.pock8s.ui.keys.QuietFocus
import io.github.johnnycube.pock8s.ui.keys.rememberFocusRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The focus in an [Overlay]; what it does is said there. */
internal class OverlayFocus(private val manager: FocusManager, private val scope: CoroutineScope) {
    val start = QuietFocus()
    val end = QuietFocus()

    /** For a screen reader, which knows nothing of [start]. */
    val title = AskedFocus(only = true)
    var inside by mutableStateOf(false)

    private var goingRound = false

    /**
     * From the last control to the first and back, after the move that would have left. Once for a key: the search asks
     * to leave for every control outside, and a sheet without a control that takes the focus must not go round for ever.
     */
    fun goRound(direction: FocusDirection) {
        if (goingRound) return
        goingRound = true
        scope.launch {
            try {
                (if (direction == FocusDirection.Next) start else end).request()
                manager.moveFocus(direction)
            } finally {
                goingRound = false
            }
        }
    }
}

@Composable
internal fun rememberOverlayFocus(): OverlayFocus {
    val manager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    return remember { OverlayFocus(manager, scope) }
}

/**
 * Brings the focus into a sheet that opened. In every input mode: Esc of a keyboard must reach the sheet also when a finger
 * opened it, and not the screen behind it. Composed beside the panel, which is there a frame after its box.
 */
@Composable
internal fun ComesInto(focus: OverlayFocus) {
    LaunchedEffect(focus) {
        repeat(FRAMES_TO_LAY_OUT) {
            withFrameNanos { }
            // A field of the content that asked for the focus as it appeared keeps it.
            if (focus.inside || focus.start.request()) return@LaunchedEffect
        }
    }
    // Left alone a screen reader takes the first thing on the screen, which on a tablet is in the pane beside the sheet.
    val rule = rememberFocusRule()
    LaunchedEffect(focus, rule) {
        if (!rule.reader) return@LaunchedEffect
        rule.waitUntilKnown()
        repeat(FRAMES_TO_LAY_OUT) {
            if (focus.inside && !focus.start.active) return@LaunchedEffect
            if (focus.title.request()) return@LaunchedEffect
            withFrameNanos { }
        }
    }
}

private const val FRAMES_TO_LAY_OUT = 3

/** On the panel. */
internal fun Modifier.overlayFocus(focus: OverlayFocus): Modifier = onFocusChanged { focus.inside = it.hasFocus }
    .focusProperties {
        onExit = {
            when (requestedFocusDirection) {
                FocusDirection.Next, FocusDirection.Previous -> {
                    val direction = requestedFocusDirection
                    cancelFocusChange()
                    focus.goRound(direction)
                }
                FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right -> cancelFocusChange()
                // A control that asks for the focus itself may take it out.
                else -> Unit
            }
        }
    }
    .focusGroup()

internal val LocalOverlayFocus = staticCompositionLocalOf<OverlayFocus?> { null }

/** On the title of a sheet that shows its own (`showTitle = false`): a heading, to which a screen reader is brought. */
@Composable
fun Modifier.sheetTitle(): Modifier {
    val heading = semantics { heading() }
    val focus = LocalOverlayFocus.current ?: return heading
    return heading.then(remember(focus) { focus.title.modifier() }).focusable()
}
