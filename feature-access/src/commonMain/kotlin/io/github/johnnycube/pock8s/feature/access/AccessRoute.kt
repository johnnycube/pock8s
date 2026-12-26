package io.github.johnnycube.pock8s.feature.access

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText

/** My Access as the shell shows it. The screen has no input to save; its scroll position is saved here. */
@Composable
fun AccessRoute(viewModel: AccessViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val copy = rememberCopyText()
    AccessScreen(state, viewModel::onIntent, modifier, onCopy = { copy(it) }, listState = rememberLazyListState())
}
