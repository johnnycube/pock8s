package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.clipboard.rememberClearClipboard
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopySecret
import io.github.johnnycube.pock8s.ui.input.LocalTextFilePicker

/**
 * The apply screen as the shell shows it, full screen. Paste reads the clipboard once, on the tap, as the terminal does;
 * never in an effect or on resume. Open file goes through the picker the app provides at its root. Back goes through
 * [ApplyIntent.Leave], which asks before it drops a manifest.
 */
@Composable
fun ApplyRoute(viewModel: ApplyViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // The suspend Clipboard API has no common way to read text yet; the older manager reads it on every target.
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val picker = LocalTextFilePicker.current
    ApplyScreen(
        state,
        viewModel.editor,
        viewModel::onIntent,
        onPaste = { viewModel.onIntent(ApplyIntent.Paste(clipboard.getText()?.text)) },
        onOpenFile = { viewModel.onIntent(ApplyIntent.OpenFile(picker)) },
        modifier = modifier,
        onCopySecret = rememberCopySecret(),
        onClearClipboard = rememberClearClipboard(),
    )
}
