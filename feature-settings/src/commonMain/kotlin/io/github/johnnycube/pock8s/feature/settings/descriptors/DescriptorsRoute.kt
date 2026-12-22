package io.github.johnnycube.pock8s.feature.settings.descriptors

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.input.LocalTextFilePicker

/** Settings › Descriptors as the shell shows it. Import goes through the picker the app provides at its root. */
@Composable
fun DescriptorsRoute(viewModel: DescriptorsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = LocalTextFilePicker.current
    DescriptorsScreen(state, viewModel::onIntent, onImport = { viewModel.onIntent(DescriptorsIntent.Import(picker)) }, modifier = modifier)
}
