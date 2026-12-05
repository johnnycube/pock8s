package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef

/**
 * The list as the shell shows it: the ViewModel's state plus the view state that must survive rotation, resizing and
 * process death. Scroll position and the pane selection are saved here; sort and filters are saved per kind by the
 * ViewModel through `SaveListPrefs`, so they also survive a restart.
 */
@Composable
fun ResourceListRoute(viewModel: ResourceListViewModel, modifier: Modifier = Modifier, detailPane: DetailPane? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selection by rememberSelection()
    val listState = rememberLazyListState()
    ResourceListScreen(
        state = state,
        onIntent = viewModel::onIntent,
        modifier = modifier,
        selection = selection,
        onSelect = { selection = it },
        listState = listState,
        detailPane = detailPane,
    )
}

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
