package io.github.johnnycube.pock8s.ui.keys

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.KeyEvent

/**
 * The keys of a hardware keyboard while no control has the focus, but the title of the screen, the start of its pane or the
 * shell itself. A screen that is typed into takes them here ([TakesLooseKeys]), where it may not take the focus: a screen reader
 * would follow it away from the title. The shell offers them before it looks for its own shortcuts.
 */
@Stable
class LooseKeys {
    internal var taker: ((KeyEvent) -> Boolean)? = null

    /** False where nothing takes the [event]. */
    fun offer(event: KeyEvent): Boolean = taker?.invoke(event) ?: false
}

/** Null outside the shell. */
val LocalLooseKeys = staticCompositionLocalOf<LooseKeys?> { null }

/** While [on], [take] gets the [LooseKeys] and says whether it used one. */
@Composable
fun TakesLooseKeys(on: Boolean, take: (KeyEvent) -> Boolean) {
    val keys = LocalLooseKeys.current ?: return
    val latest by rememberUpdatedState(take)
    DisposableEffect(keys, on) {
        val taker: (KeyEvent) -> Boolean = { latest(it) }
        if (on) keys.taker = taker
        onDispose { if (keys.taker === taker) keys.taker = null }
    }
}
