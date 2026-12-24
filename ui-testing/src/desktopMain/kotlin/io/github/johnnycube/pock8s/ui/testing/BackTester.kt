package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import io.github.johnnycube.pock8s.ui.overlay.LocalSystemBack

/**
 * The system's Back for a desktop test: what [Provide]'s content registers through `LocalSystemBack` runs on [press], the
 * one composed last, as Android's `BackHandler` does.
 */
class BackTester {
    private val handlers = mutableListOf<() -> Unit>()

    @Composable
    fun Provide(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalSystemBack provides { onBack -> Register(onBack) }, content = content)
    }

    /** Presses Back; false when nothing took it, so it would be the screen's. */
    fun press(): Boolean {
        val handler = handlers.lastOrNull() ?: return false
        handler()
        return true
    }

    @Composable
    private fun Register(onBack: () -> Unit) {
        val current by rememberUpdatedState(onBack)
        DisposableEffect(Unit) {
            val handler = { current() }
            handlers += handler
            onDispose { handlers -= handler }
        }
    }
}
