package io.github.johnnycube.pock8s.feature.palette

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextChange
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.usecase.browse.ClusterTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.KindTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.NamespaceTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteContext
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteResolution
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The command palette (spec, "Command palette"). Each keystroke resolves the line with the domain's
 * `ResolvePaletteCommand` against the active cluster's discovery, so `po`, `deploy` and a CRD's short name mean what
 * `kubectl` would make of them on that cluster. Enter runs the line through the same switch use cases as the chips;
 * nothing here decides or writes on its own, and write verbs only say they are not available in v0.1.
 *
 * App-scoped like the shell. The typed line lives in the [SavedStateHandle], and each opening carries the shell's
 * request id, so rotation keeps a half-typed line while a new opening starts from its prefill.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PaletteViewModel(
    private val savedState: SavedStateHandle,
    private val useCases: PaletteUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val input = savedState.getMutableStateFlow(KEY_INPUT, "")
    private val effectChannel = Channel<PaletteEffect>(Channel.BUFFERED)

    /** One-off requests to the shell around the palette: close it, open a picker instead. */
    val effects: Flow<PaletteEffect> = effectChannel.receiveAsFlow()

    private val sharing = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS)
    private val browse: Flow<BrowseContext?> = useCases.observeBrowseContext().shareIn(scope, sharing, replay = 1)

    private val catalog: Flow<KindCatalog?> = browse
        .map { context -> context?.let { it.cluster.id to it.namespace } }
        .distinctUntilChanged()
        .flatMapLatest { key ->
            key?.let { (cluster, namespace) -> useCases.observeKinds(cluster, namespace).map { (it as? KindsState.Ready)?.catalog } }
                ?: flowOf(null)
        }
        .onStart { emit(null) }
        .shareIn(scope, sharing, replay = 1)

    private val history: Flow<PickerHistory> = browse.map { it?.cluster?.id }.distinctUntilChanged().flatMapLatest { cluster ->
        cluster?.let { useCases.observeHistory(it, HistoryType.COMMAND) } ?: flowOf(PickerHistory())
    }.onStart { emit(PickerHistory()) }

    private val context: Flow<PaletteContext> = combine(
        browse,
        catalog,
        useCases.observeClusters().onStart { emit(emptyList()) },
        navigator.stack,
    ) { browse, catalog, clusters, stack ->
        PaletteContext(browse, catalog, clusters, selection = (stack.top as? Route.Detail)?.ref)
    }.shareIn(scope, sharing, replay = 1)

    private val resolution: Flow<PaletteResolution> = combine(input, context) { line, context -> useCases.resolve(line, context) }

    /** Objects of the list in view, while the line is a name search. */
    private val objects: Flow<List<ResourceRow>> = combine(resolution, browse, catalog) { resolution, browse, catalog ->
        val text = (resolution as? PaletteResolution.Search)?.text
        if (text == null || text.length < MIN_SEARCH || browse == null) null else listQuery(browse, catalog)
    }.distinctUntilChanged().flatMapLatest { target ->
        target?.let { (cluster, query) -> useCases.observeResourceList(cluster, query).map(::rowsOf) } ?: flowOf(emptyList())
    }.onStart { emit(emptyList()) }

    val state: StateFlow<PaletteState> = combine(
        input,
        resolution,
        context,
        history,
        objects,
    ) { line, resolution, context, history, objects ->
        PaletteState(
            input = line,
            rows = PaletteRows.build(line, resolution, context.catalog, context.clusters, history, objects),
            kindsKnown = context.catalog != null,
        )
    }.stateIn(scope, sharing, PaletteState(input = input.value))

    fun onIntent(intent: PaletteIntent) {
        when (intent) {
            is PaletteIntent.Open -> if (savedState.get<Long>(KEY_REQUEST) != intent.requestId) {
                savedState[KEY_REQUEST] = intent.requestId
                input.value = intent.prefill
            }
            is PaletteIntent.Type -> input.value = intent.input.take(MAX_INPUT)
            is PaletteIntent.Run -> viewModelScope.launch { run(intent.row) }
            is PaletteIntent.Pin -> viewModelScope.launch {
                val cluster = activeCluster() ?: return@launch
                useCases.setFavourite(cluster, HistoryType.COMMAND, intent.input.trim(), intent.pinned)
            }
            PaletteIntent.Close -> effectChannel.trySend(PaletteEffect.Close)
        }
    }

    private suspend fun run(row: PaletteRow) {
        when (row) {
            is PaletteRow.Object -> openObject(row.ref, record = input.value)
            is PaletteRow.Command -> runLine(row.input)
            is PaletteRow.Kind -> runLine(row.input)
            is PaletteRow.Choice -> runLine(row.input)
            is PaletteRow.Recent -> runLine(row.input)
            is PaletteRow.Pin -> runLine(row.input)
        }
    }

    /** Resolves [line] again at the moment it runs: the rows on screen may be one keystroke old. */
    private suspend fun runLine(line: String) {
        val context = context.first()
        val cluster = context.browse?.cluster?.id
        val done = when (val resolution = useCases.resolve(line, context)) {
            is PaletteResolution.ChangeContext -> apply(resolution.change, resolution.filter)
            is PaletteResolution.ApplyFilter -> filterList(context.browse, resolution.filter)
            is PaletteResolution.OpenPicker -> {
                effectChannel.send(PaletteEffect.OpenPicker(PaletteRows.slotOf(resolution.picker)))
                return
            }
            is PaletteResolution.Navigate -> navigate(resolution.target)
            is PaletteResolution.Search -> {
                // One match is unambiguous enough to open; several stay on screen to pick from.
                val match = state.value.rows.filterIsInstance<PaletteRow.Object>().singleOrNull()
                if (match != null) openObject(match.ref, record = line)
                return
            }
            // These explain themselves in the preview; nothing runs.
            PaletteResolution.Empty,
            is PaletteResolution.NotAvailable,
            is PaletteResolution.Invalid,
            is PaletteResolution.ChooseKind,
            -> false
        }
        if (!done) return
        cluster?.let { useCases.recordCommand(it, line) }
        finish()
    }

    private suspend fun apply(change: ContextChange, filter: ListFilter?): Boolean {
        change.cluster?.let { target ->
            if (useCases.switchCluster(ClusterTarget.To(target)) is Outcome.Failure) return false
        }
        val cluster = activeCluster() ?: return false
        change.namespace?.let { scope ->
            if (useCases.switchNamespace(cluster, NamespaceTarget.To(scope)) is Outcome.Failure) return false
        }
        change.kind?.let { kind ->
            if (useCases.switchKind(cluster, KindTarget.To(kind)) is Outcome.Failure) return false
        }
        val browse = useCases.observeBrowseContext().first() ?: return false
        // The shell returns to the list root on every context change; navigating here also covers `po` while on pods.
        navigator.navigate(Route.ResourceList(browse.cluster.id, browse.kind, browse.namespace, filter))
        return true
    }

    private fun filterList(browse: BrowseContext?, filter: ListFilter): Boolean {
        val shown = navigator.stack.value.top as? Route.ResourceList
        val list = shown ?: browse?.let { Route.ResourceList(it.cluster.id, it.kind, it.namespace) } ?: return false
        navigator.navigate(list.copy(filter = filter))
        return true
    }

    private fun navigate(target: NavTarget): Boolean {
        val route = Route.from(target)
        if (target is NavTarget.Detail) navigator.drill(route) else navigator.navigate(route)
        return true
    }

    private suspend fun openObject(ref: ObjectRef, record: String) {
        val browse = useCases.observeBrowseContext().first() ?: return
        navigator.navigate(Route.ResourceList(browse.cluster.id, browse.kind, browse.namespace))
        navigator.drill(Route.Detail(browse.cluster.id, ref))
        useCases.recordCommand(browse.cluster.id, record)
        finish()
    }

    private suspend fun finish() {
        input.value = ""
        effectChannel.send(PaletteEffect.Close)
    }

    private suspend fun activeCluster(): ClusterId? = useCases.observeBrowseContext().first()?.cluster?.id

    private fun listQuery(browse: BrowseContext, catalog: KindCatalog?): Pair<ClusterId, ListQuery> {
        val scope = catalog?.find(browse.kind)?.let { NamespaceScope.effective(it, browse.namespace) } ?: browse.namespace
        return browse.cluster.id to ListQuery(browse.kind, scope)
    }

    private fun rowsOf(state: ListState): List<ResourceRow> = when (state) {
        is ListState.Ready -> state.table.rows
        is ListState.Syncing -> state.previous?.rows.orEmpty()
        is ListState.Unreachable -> state.stale?.rows.orEmpty()
        is ListState.Forbidden, is ListState.Failed -> emptyList()
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MIN_SEARCH = 2
        const val MAX_INPUT = 512
        const val KEY_INPUT = "palette.input"
        const val KEY_REQUEST = "palette.request"
    }
}
