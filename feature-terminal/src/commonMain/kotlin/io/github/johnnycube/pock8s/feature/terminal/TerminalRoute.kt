package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopySensitiveText

/**
 * The terminal as the shell shows it. A copy of the screen is always sensitive: a terminal shows whatever the pod
 * prints, secrets included. Paste reads the clipboard only when the user taps Paste.
 */
@Composable
fun TerminalRoute(viewModel: TerminalViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val frame by viewModel.frame.collectAsStateWithLifecycle()

    // The suspend Clipboard API has no common way to read text yet; the older manager reads it on every target.
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val copy = rememberCopySensitiveText()
    TerminalScreen(
        state,
        frame,
        viewModel::onIntent,
        modifier,
        onCopy = { copy(it) },
        onPaste = { clipboard.getText()?.text },
    )
}
