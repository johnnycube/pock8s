package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.feature.detail.kit.rememberCopyText

/**
 * The detail as the shell shows it: full screen with [onBack] on compact windows, or in the list's pane with
 * [onClose] on medium and expanded windows. Folds, sections and scroll positions are saved here; the tab in the
 * ViewModel's saved state.
 */
@Composable
fun DetailRoute(viewModel: DetailViewModel, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, onClose: (() -> Unit)? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DetailScreen(
        state = state,
        onIntent = viewModel::onIntent,
        modifier = modifier,
        onCopy = rememberCopyText(),
        onBack = onBack,
        onClose = onClose,
    )
}
