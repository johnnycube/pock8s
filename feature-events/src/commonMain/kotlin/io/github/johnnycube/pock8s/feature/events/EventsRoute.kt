package io.github.johnnycube.pock8s.feature.events

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.activity.LocalPaneHandoff
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText

/** The stream as the shell shows it. Scroll is saved here; the toggles in the ViewModel's saved state. */
@Composable
fun EventsRoute(viewModel: EventsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // A namespace switch replaces this route; the pane's handoff keeps the old stream's rows, dimmed, until the new one
    // has its first events. Only for the same cluster.
    val handoff = LocalPaneHandoff.current
    val previous = remember(viewModel) { (handoff?.peek() as? EventsHandoff)?.takeIf { it.key == viewModel.handoffKey }?.state }
    val settled = state.content != EventsContent.Syncing
    LaunchedEffect(handoff, state, settled) { if (settled) handoff?.put(EventsHandoff(viewModel.handoffKey, state)) }
    val copy = rememberCopyText()
    EventsScreen(
        state,
        viewModel::onIntent,
        modifier,
        onCopy = { copy(it) },
        listState = rememberLazyListState(),
        previous = previous,
    )
}

internal class EventsHandoff(val key: Any, val state: EventsScreenState)
