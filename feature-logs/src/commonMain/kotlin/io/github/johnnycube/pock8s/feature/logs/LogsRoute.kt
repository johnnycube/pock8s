package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopySensitiveText
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText

/**
 * The log viewer as the shell shows it. Collecting with the lifecycle is what stops the streams in the background:
 * below STARTED the ViewModel loses its subscriber. Scroll is saved here, everything else the user chose in the
 * ViewModel's saved state.
 */
@Composable
fun LogsRoute(viewModel: LogsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val copy = rememberCopyText()
    val copySensitive = rememberCopySensitiveText()
    // The admin's `kubectl` command is a plain copy; log lines are sensitive.
    LogsScreen(
        state,
        viewModel::onIntent,
        modifier,
        onCopy = { copy(it) },
        listState = rememberLazyListState(),
        onCopySensitive = { copySensitive(it) },
    )
}
