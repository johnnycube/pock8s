package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The edit screen as the shell shows it, full screen. Back goes through [EditIntent.Leave], which asks before it drops a draft. */
@Composable
fun EditRoute(viewModel: EditViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    EditScreen(state, viewModel.editor, viewModel::onIntent, modifier)
}
