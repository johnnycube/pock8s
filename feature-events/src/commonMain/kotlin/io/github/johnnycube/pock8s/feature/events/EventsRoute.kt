package io.github.johnnycube.pock8s.feature.events

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.feature.events.kit.rememberCopyText

/** The stream as the shell shows it. Scroll is saved here; the toggles in the ViewModel's saved state. */
@Composable
fun EventsRoute(viewModel: EventsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    EventsScreen(state, viewModel::onIntent, modifier, onCopy = rememberCopyText(), listState = rememberLazyListState())
}
