package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopySecret
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopySensitiveText
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText

/**
 * The detail as the shell shows it: full screen with [onBack] on compact windows, or in the list's pane with
 * [onClose] on medium and expanded windows. Folds, sections and scroll positions are saved here; the tab in the
 * ViewModel's saved state.
 */
@Composable
fun DetailRoute(viewModel: DetailViewModel, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, onClose: (() -> Unit)? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) {
        viewModel.onIntent(DetailIntent.OnScreen(true))
        onDispose { viewModel.onIntent(DetailIntent.OnScreen(false)) }
    }
    DetailScreen(
        state = state,
        onIntent = viewModel::onIntent,
        modifier = modifier,
        // Names and `kubectl` commands are plain copies; the YAML is sensitive.
        onCopy = rememberCopyText(),
        onBack = onBack,
        onClose = onClose,
        onCopySensitive = rememberCopySensitiveText(),
        // A Secret's value: exactly, or not at all (M4-12).
        onCopySecret = rememberCopySecret(),
    )
}
