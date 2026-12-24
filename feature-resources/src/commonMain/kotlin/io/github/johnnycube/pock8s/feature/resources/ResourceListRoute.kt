package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.ui.activity.LocalPaneHandoff

/**
 * The list as the shell shows it: the ViewModel's state plus the view state that must survive rotation, resizing and
 * process death. Scroll position and the pane selection are saved here; sort and filters are saved per kind by the
 * ViewModel through `SaveListPrefs`, so they also survive a restart.
 *
 * A namespace switch replaces this route, and with it the ViewModel. Through the pane's [LocalPaneHandoff] the new list
 * gets what the old one showed and keeps it on screen, dimmed, until its own first data arrives; only for the same
 * cluster and kind, because rows of another kind in its place would mislead.
 */
@Composable
fun ResourceListRoute(viewModel: ResourceListViewModel, modifier: Modifier = Modifier, detailPane: DetailPane? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Handed on unread: only the text of an age reads it, so a second composes no more than the ages that changed.
    val now = viewModel.now.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) {
        viewModel.onIntent(ListIntent.OnScreen(true))
        onDispose { viewModel.onIntent(ListIntent.OnScreen(false)) }
    }
    var selection by rememberSelection()
    val listState = rememberLazyListState()
    val handoff = LocalPaneHandoff.current
    val previous = remember(viewModel) { (handoff?.peek() as? ListHandoff)?.takeIf { it.key == viewModel.handoffKey }?.state }
    val settled = state.content != ListContent.Syncing
    LaunchedEffect(handoff, state, settled) { if (settled) handoff?.put(ListHandoff(viewModel.handoffKey, state)) }
    ResourceListScreen(
        state = state,
        onIntent = viewModel::onIntent,
        modifier = modifier,
        selection = selection,
        onSelect = { selection = it },
        listState = listState,
        detailPane = detailPane,
        previous = previous,
        clock = remember(now) { { now.value } },
    )
}

/** What a list leaves for the list that replaces it: only reused for the same [key], see [ResourceListViewModel.handoffKey]. */
internal class ListHandoff(val key: Any, val state: ResourceListState)

@Composable
internal fun rememberSelection(): MutableState<ObjectRef?> = rememberSaveable(saver = SelectionSaver) { mutableStateOf(null) }

/** No namespace is spelled with a character no namespace name can contain. */
private const val NO_NAMESPACE = "\u0000"

internal val SelectionSaver: Saver<MutableState<ObjectRef?>, List<String>> = Saver(
    save = { state -> state.value?.let { listOf(it.kind.group, it.kind.kind, it.namespace ?: NO_NAMESPACE, it.name) } ?: emptyList() },
    restore = { saved ->
        mutableStateOf(
            saved.takeIf { it.size == 4 }?.let { (group, kind, namespace, name) ->
                ObjectRef(GroupKind(group, kind), namespace.takeIf { it != NO_NAMESPACE }, name)
            },
        )
    },
)
