package io.github.johnnycube.pock8s.feature.palette

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterHits
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNames
import io.github.johnnycube.pock8s.domain.model.ContextChange
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.SearchPolicy
import io.github.johnnycube.pock8s.domain.model.SearchScope
import io.github.johnnycube.pock8s.domain.model.SearchStatus
import io.github.johnnycube.pock8s.domain.palette.PaletteEdit
import io.github.johnnycube.pock8s.domain.usecase.browse.ClusterTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.KindTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.NamespaceTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteContext
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteResolution
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteSuggestions
import io.github.johnnycube.pock8s.domain.usecase.browse.Picker
import io.github.johnnycube.pock8s.domain.usecase.browse.SuggestionRequest
import io.github.johnnycube.pock8s.domain.usecase.browse.SuggestionStatus
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * The command palette (spec, "Command palette"). Each keystroke resolves the line with the domain's
 * `ResolvePaletteCommand` against the active cluster's discovery, so `po`, `deploy` and a CRD's short name mean what
 * `kubectl` would make of them on that cluster. Enter runs the line through the same switch use cases as the chips;
 * nothing here decides or writes on its own, and write verbs only say they are not available in v0.1.
 *
 * While typing, `ObservePaletteSuggestions` offers what fits the word at the caret: kinds, the target cluster's
 * namespaces, clusters, the parts that may follow. A tap on a suggestion runs the line with it; a completion (long-press,
 * the insert arrow, Tab) puts it into the line and stays open for the next word. Where the namespaces are listed, the
 * top row already runs the best match, so `deploy kub` Enter goes to `kube-system`.
 *
 * App-scoped like the shell. The typed line and its caret live in the [SavedStateHandle], and each opening carries the
 * shell's request id, so rotation keeps a half-typed line while a new opening starts from its prefill.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class PaletteViewModel(
    private val savedState: SavedStateHandle,
    private val useCases: PaletteUseCases,
    private val navigator: Navigator,
    computation: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val line = MutableStateFlow(
        savedState.get<String>(KEY_INPUT).orEmpty().let { text -> Line(text, savedState.get<Int>(KEY_CARET) ?: text.length) },
    )
    private val searchScope = MutableStateFlow(
        savedState.get<String>(KEY_SCOPE)?.let { saved -> SearchScope.entries.firstOrNull { it.name == saved } } ?: SearchScope.CLUSTER,
    )
    private val effectChannel = Channel<PaletteEffect>(Channel.BUFFERED)

    /** One-off requests to the shell around the palette: close it, open a picker instead. */
    val effects: Flow<PaletteEffect> = effectChannel.receiveAsFlow()

    private val sharing = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS)
    private val browse: Flow<BrowseContext?> = useCases.observeBrowseContext().shareIn(scope, sharing, replay = 1)

    /** The kinds of the active cluster with the namespace their RBAC split was made for. */
    private val kinds: Flow<Pair<NamespaceScope, KindsState.Ready>?> = browse
        .map { context -> context?.let { it.cluster.id to it.namespace } }
        .distinctUntilChanged()
        .flatMapLatest { key ->
            key?.let { (cluster, namespace) ->
                useCases.observeKinds(cluster, namespace).map { state -> (state as? KindsState.Ready)?.let { namespace to it } }
            } ?: flowOf(null)
        }
        .onStart { emit(null) }
        .shareIn(scope, sharing, replay = 1)

    private val catalog: Flow<KindCatalog?> = kinds.map { it?.second?.catalog }.distinctUntilChanged()

    /** What the kind picker keeps behind its counter row; the palette finds these kinds and labels them. */
    private val restricted: Flow<PaletteRows.Restricted> = kinds.map { known ->
        known?.let { (namespace, ready) -> PaletteRows.Restricted(ready.restricted.map { it.groupKind }.toSet(), namespace) }
            ?: PaletteRows.Restricted.None
    }.distinctUntilChanged()

    private val history: Flow<PickerHistory> = browse.map { it?.cluster?.id }.distinctUntilChanged().flatMapLatest { cluster ->
        cluster?.let { useCases.observeHistory(it, HistoryType.COMMAND) } ?: flowOf(PickerHistory())
    }.onStart { emit(PickerHistory()) }

    /** Descriptor aliases of the active cluster's kinds; none until its catalog and the descriptors are loaded. */
    private val aliases: Flow<Map<GroupKind, Set<String>>> = browse.map {
        it?.cluster?.id
    }.distinctUntilChanged().flatMapLatest { cluster ->
        cluster?.let { useCases.observeKindAliases(it) } ?: flowOf(emptyMap())
    }.onStart { emit(emptyMap()) }

    private val context: Flow<PaletteContext> = combine(
        browse,
        catalog,
        useCases.observeClusters().onStart { emit(emptyList()) },
        navigator.stack,
        aliases,
    ) { browse, catalog, clusters, stack, aliases ->
        PaletteContext(browse, catalog, clusters, selection = (stack.top as? Route.Detail)?.ref, aliases = aliases)
    }.shareIn(scope, sharing, replay = 1)

    private val suggestions: Flow<PaletteSuggestions> = useCases.suggest(
        combine(line, context) { line, context -> SuggestionRequest(line.text, line.caret, context) },
    ).onStart { emit(PaletteSuggestions()) }.shareIn(scope, sharing, replay = 1)

    /** The line, its suggestions and what the top row would do. Suggestions made for an older line are not used. */
    private val current: Flow<Current> = combine(line, context, suggestions) { line, context, suggestions ->
        val fresh = suggestions.takeIf { it.input == line.text && it.caret == line.caret } ?: PaletteSuggestions(line.text, line.caret)
        Current(line, context, fresh, fresh.topHit ?: line.text, PaletteResolution.Empty)
    }.transformLatest { typed ->
        // What the line does shows at once. A verb is then checked against the user's permissions, which may have to
        // ask the cluster; a denial replaces the preview when it arrives, and typing on never waits for it.
        emit(typed.copy(resolution = useCases.resolve(typed.command, typed.context)))
        val checked = useCases.checkVerb(typed.command, typed.context)
        if (checked !== typed.context) emit(typed.copy(context = checked, resolution = useCases.resolve(typed.command, checked)))
    }.shareIn(scope, sharing, replay = 1)

    /** The loading notice waits, so a list that arrives quickly never flashes it. */
    private val notice: Flow<PaletteNotice?> = current.map { it.suggestions.status }.distinctUntilChanged().transformLatest { status ->
        when (status) {
            SuggestionStatus.READY -> emit(null)
            SuggestionStatus.FORBIDDEN -> emit(PaletteNotice.FORBIDDEN)
            SuggestionStatus.UNAVAILABLE -> emit(PaletteNotice.UNAVAILABLE)
            SuggestionStatus.LOADING -> {
                emit(null)
                delay(LOADING_NOTICE_DELAY_MILLIS)
                emit(PaletteNotice.LOADING)
            }
        }
    }.onStart { emit(null) }

    /** Objects of the list in view, while the line is a name search; its descriptor reads the rows on [computation]. */
    private val objects: Flow<List<ResourceRow>> = combine(current, browse, catalog) { current, browse, catalog ->
        val text = (current.resolution as? PaletteResolution.Search)?.text
        if (text == null || text.length < MIN_SEARCH || browse == null) null else listQuery(browse, catalog)
    }.distinctUntilChanged().flatMapLatest { target ->
        target?.let { (cluster, query) -> useCases.observeDescribedList(cluster, query).map { rowsOf(it.state) } } ?: flowOf(emptyList())
    }.flowOn(computation).onStart { emit(emptyList()) }

    /**
     * The names of every cluster while the line is a search of [SearchPolicy.MIN_QUERY] characters or more and the
     * scope is all clusters. Keyed on that alone, not on the text: the names are read once and every keystroke matches
     * them again without a request. Typing flips a line between a search and a kind as a word grows into a kind name or
     * past it, so the key settles for [ACROSS_SETTLE_MILLIS] before a search starts or stops, and a search that does
     * start soon after uses the names the last one read ([SearchPolicy.keepNames]). Leaving the search, switching back
     * to this cluster or closing the palette cancels what still reads, the session a glance opened included.
     */
    private val clusterNames: Flow<List<ClusterNames>> = combine(current, searchScope) { current, scope ->
        scope == SearchScope.ALL_CLUSTERS && acrossText(current) != null
    }.distinctUntilChanged().debounce(ACROSS_SETTLE_MILLIS).distinctUntilChanged().flatMapLatest { searching ->
        if (searching) useCases.searchClusters() else flowOf(emptyList())
    }.onStart { emit(emptyList()) }

    private val found: Flow<Found> = combine(objects, clusterNames, searchScope, current) { objects, names, scope, current ->
        val text = acrossText(current)
        val hits = if (scope == SearchScope.ALL_CLUSTERS && text != null) {
            names.map { ClusterHits.of(it, text, useCases.searchClusters.kinds, PaletteRows.MAX_OBJECTS) }
        } else {
            emptyList()
        }
        Found(objects, hits, scope)
    }

    val state: StateFlow<PaletteState> = combine(current, history, found, notice, restricted) {
            current,
            history,
            found,
            notice,
            restricted,
        ->
        val context = current.context
        PaletteState(
            input = current.line.text,
            caret = current.line.caret,
            rows = PaletteRows.build(
                current.line.text,
                current.command,
                current.resolution,
                current.suggestions,
                context.catalog,
                context.clusters,
                history,
                found.objects,
                restricted,
                found.scope,
                found.hits,
            ).let { rows -> if (current.line.refused) rows.map(::refused) else rows },
            kindsKnown = context.catalog != null,
            accept = current.suggestions.accept,
            ghost = current.suggestions.ghost,
            notice = notice,
            scope = found.scope,
            typed = current.line.typed,
        )
    }.stateIn(scope, sharing, PaletteState(input = line.value.text, caret = line.value.caret))

    fun onIntent(intent: PaletteIntent) {
        when (intent) {
            is PaletteIntent.Open -> if (savedState.get<Long>(KEY_REQUEST) != intent.requestId) {
                savedState[KEY_REQUEST] = intent.requestId
                setLine(intent.prefill, intent.prefill.length)
            }
            is PaletteIntent.Type -> setLine(cleanInput(intent.input), intent.caret, intent.edit)
            is PaletteIntent.Complete -> (intent.row?.edit ?: state.value.accept.takeIf { intent.row == null })?.let(::edit)
            is PaletteIntent.Run -> viewModelScope.launch { run(intent.row) }
            is PaletteIntent.Pin -> viewModelScope.launch {
                val cluster = activeCluster() ?: return@launch
                useCases.setFavourite(cluster, HistoryType.COMMAND, intent.input.trim(), intent.pinned)
            }
            is PaletteIntent.SetScope -> setScope(intent.scope)
            PaletteIntent.Close -> effectChannel.trySend(PaletteEffect.Close)
        }
    }

    /** [edit] is the field's number of the change, none for a line the ViewModel sets itself. */
    private fun setLine(text: String, caret: Int, edit: Int = 0) {
        val next = Line(text, caret.coerceIn(0, text.length), typed = maxOf(line.value.typed, edit))
        line.value = next
        savedState[KEY_INPUT] = next.text
        savedState[KEY_CARET] = next.caret
    }

    private fun setScope(scope: SearchScope) {
        searchScope.value = scope
        savedState[KEY_SCOPE] = scope.name
    }

    /** The text of a line that searches all clusters when the scope says so. */
    private fun acrossText(current: Current): String? =
        (current.resolution as? PaletteResolution.Search)?.text?.takeIf { it.length >= SearchPolicy.MIN_QUERY }

    private fun edit(edit: PaletteEdit) = setLine(cleanInput(edit.text), edit.caret)

    private fun refused(row: PaletteRow): PaletteRow {
        val preview = (row as? PaletteRow.Command)?.preview as? Preview.InvalidSelector ?: return row
        return row.copy(preview = preview.copy(refused = true))
    }

    /**
     * [line] does not run. A suggestion, pin or recent line is put into the input, so its reason shows in place of a
     * tap that does nothing; a refused selector is marked, so the reason is announced now and not on every keystroke.
     */
    private fun refuse(line: String, selector: Boolean) {
        if (this.line.value.text != line) setLine(cleanInput(line), line.length)
        if (selector) this.line.value = this.line.value.copy(refused = true)
    }

    /** A tap acts: a suggestion runs the line it would make, so `deploy kub` and a tap on `kube-system` go there. */
    private suspend fun run(row: PaletteRow) {
        when (row) {
            is PaletteRow.Object -> open(row, record = line.value.text)
            is PaletteRow.Scope -> setScope(if (row.scope == SearchScope.CLUSTER) SearchScope.ALL_CLUSTERS else SearchScope.CLUSTER)
            is PaletteRow.ClusterResult -> resolve(row)
            is PaletteRow.Command -> runLine(row.input)
            is PaletteRow.Kind -> runLine(row.edit.line)
            is PaletteRow.Choice -> runLine(row.edit.line)
            is PaletteRow.Namespace -> runLine(row.edit.line)
            is PaletteRow.AllNamespaces -> runLine(row.edit.line)
            is PaletteRow.Cluster -> runLine(row.edit.line)
            // Nothing to run yet: the part needs its value first.
            is PaletteRow.Grammar -> edit(row.edit)
            is PaletteRow.NamespacePicker -> pickNamespace(row.line)
            is PaletteRow.Recent -> runLine(row.input)
            is PaletteRow.Pin -> runLine(row.input)
        }
    }

    /**
     * The full picker lists the active cluster's namespaces and switches only the namespace, so the rest of the line
     * (kind, `@context`) is applied first; the picker then completes it.
     */
    private suspend fun pickNamespace(line: String) {
        when (val resolution = useCases.resolve(line, context.first())) {
            is PaletteResolution.ChangeContext -> if (!apply(resolution.context, resolution.filter, resolution.labels)) return
            is PaletteResolution.OpenPicker -> if (resolution.picker != Picker.NAMESPACE) return
            else -> return
        }
        setLine("", 0)
        effectChannel.send(PaletteEffect.OpenPicker(ContextSlot.NAMESPACE))
    }

    /** Resolves [line] again at the moment it runs: the rows on screen may be one keystroke old. */
    private suspend fun runLine(line: String) {
        val known = context.first()
        // Enter does not wait for a slow permission review: after a short while the answer counts as unknown, the line
        // runs and the server decides.
        val context = withTimeoutOrNull(VERB_CHECK_TIMEOUT) { useCases.checkVerb(line, known) } ?: known
        val cluster = context.browse?.cluster?.id
        val done = when (val resolution = useCases.resolve(line, context)) {
            is PaletteResolution.ChangeContext -> apply(resolution.context, resolution.filter, resolution.labels)
            is PaletteResolution.ApplyFilter -> filterList(context.browse, resolution.filter, resolution.labels)
            is PaletteResolution.OpenPicker -> {
                effectChannel.send(PaletteEffect.OpenPicker(PaletteRows.slotOf(resolution.picker)))
                return
            }
            is PaletteResolution.Navigate -> navigate(resolution.target)
            is PaletteResolution.Search -> {
                // One match is unambiguous enough to open; several stay on screen to pick from. Across clusters only
                // once every cluster has answered: the one hit so far may be the first of several, in another cluster.
                val rows = state.value.rows
                val searching = rows.any { it is PaletteRow.ClusterResult && it.status in RUNNING }
                val match = rows.filterIsInstance<PaletteRow.Object>().singleOrNull()
                if (match != null && !searching) open(match, record = line)
                return
            }
            // These say why in the preview of the line; nothing runs.
            is PaletteResolution.Invalid -> {
                refuse(line, selector = false)
                false
            }
            is PaletteResolution.InvalidSelector -> {
                refuse(line, selector = true)
                false
            }
            // These explain themselves in the preview; nothing runs.
            PaletteResolution.Empty,
            is PaletteResolution.NotAvailable,
            is PaletteResolution.NotOffered,
            is PaletteResolution.Denied,
            is PaletteResolution.ChooseKind,
            -> false
        }
        if (!done) return
        cluster?.let { useCases.recordCommand(it, line) }
        finish()
    }

    /** [labels] becomes the list's label filter, which Back drops first, as a tapped label's. */
    private suspend fun apply(change: ContextChange, filter: ListFilter.Text?, labels: LabelSelector?): Boolean {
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
        navigator.navigate(Route.ResourceList(browse.cluster.id, browse.kind, browse.namespace, filter, labelFilter = labels))
        return true
    }

    /**
     * `/text` and `/-l selector` on the list on screen, as its own filter field takes them: the list, the filter a drill
     * opened it with and the stack stay. The text is saved where the field keeps it; a selector filters the list where
     * it is, as a label tapped in its pane does ([Navigator.setLabelFilter]): pushed onto it, so Back returns to it
     * unfiltered. Without a list on screen the dock's list opens filtered.
     */
    private suspend fun filterList(browse: BrowseContext?, filter: ListFilter.Text?, labels: LabelSelector?): Boolean {
        val shown = navigator.stack.value.top as? Route.ResourceList
        if (shown == null) {
            val list = browse?.let { Route.ResourceList(it.cluster.id, it.kind, it.namespace) } ?: return false
            navigator.navigate(list.copy(filter = filter, labelFilter = labels))
            return true
        }
        filter?.let { useCases.saveListText(shown.cluster, shown.kind, it) }
        labels?.let { navigator.setLabelFilter(shown, it) }
        return true
    }

    private fun navigate(target: NavTarget): Boolean {
        val route = Route.from(target)
        when (target) {
            // The detail and the log of the object on screen are one level deeper; Back returns to it.
            is NavTarget.Detail, is NavTarget.Logs -> navigator.drill(route)
            // My Access opens above what is shown, as from the pickers; a second one replaces the first.
            is NavTarget.Access -> {
                val top = navigator.stack.value.top
                if (top != route) {
                    if (top is Route.Access) navigator.back()
                    navigator.drill(route)
                }
            }
            // The apply screen opens above what is shown, as from a list; this cluster's already on top is kept with its
            // text, another cluster's is not the one asked for.
            is NavTarget.Apply -> if ((navigator.stack.value.top as? Route.Apply)?.cluster != target.cluster) navigator.drill(route)
            // The Helm releases open above what is shown, as from the pickers; the same list on top stays.
            is NavTarget.HelmReleases -> if (navigator.stack.value.top != route) navigator.drill(route)
            else -> navigator.navigate(route)
        }
        return true
    }

    private suspend fun open(row: PaletteRow.Object, record: String) {
        val cluster = row.cluster ?: return openObject(row.ref, record)
        // The shell switches to the object's cluster, namespace and kind and opens it, as from Home's feed.
        useCases.observeBrowseContext().first()?.cluster?.id?.let { useCases.recordCommand(it, record) }
        setLine("", 0)
        effectChannel.send(PaletteEffect.OpenObject(cluster.id, row.ref))
        effectChannel.send(PaletteEffect.Close)
    }

    /**
     * A tap on a cluster's result opens the screen that resolves why it could not be searched: its login, the review
     * of its server, the phone's prompt or its missing credential. This is the only way from the search to those screens; the search never goes there by itself.
     */
    private suspend fun resolve(row: PaletteRow.ClusterResult) {
        val route = when (row.status) {
            SearchStatus.SIGN_IN -> Route.ClusterLogin(row.cluster.id)
            SearchStatus.REVIEW_SERVER, SearchStatus.NOT_TRUSTED_YET -> Route.ServerTrust(row.cluster.id)
            SearchStatus.CONFIRM_IDENTITY -> Route.ConfirmIdentity(row.cluster.id)
            SearchStatus.ADD_CREDENTIAL -> Route.ClusterCredential(row.cluster.id)
            else -> return
        }
        navigator.drill(route)
        finish()
    }

    private suspend fun openObject(ref: ObjectRef, record: String) {
        val browse = useCases.observeBrowseContext().first() ?: return
        navigator.navigate(Route.ResourceList(browse.cluster.id, browse.kind, browse.namespace))
        navigator.drill(Route.Detail(browse.cluster.id, ref))
        useCases.recordCommand(browse.cluster.id, record)
        finish()
    }

    private suspend fun finish() {
        setLine("", 0)
        effectChannel.send(PaletteEffect.Close)
    }

    private suspend fun activeCluster(): ClusterId? = useCases.observeBrowseContext().first()?.cluster?.id

    private fun listQuery(browse: BrowseContext, catalog: KindCatalog?): Pair<ClusterId, ListQuery> {
        val scope = catalog?.find(browse.kind)?.let { NamespaceScope.effective(it, browse.namespace) } ?: browse.namespace
        return browse.cluster.id to ListQuery(browse.kind, scope)
    }

    /** With the health the list shows for them ([ResourceTable.withHealthOfKind]). */
    private fun rowsOf(state: ListState): List<ResourceRow> = when (state) {
        is ListState.Ready -> state.table
        is ListState.Syncing -> state.previous
        is ListState.Unreachable -> state.stale
        is ListState.Forbidden, is ListState.Failed -> null
    }?.withHealthOfKind()?.rows.orEmpty()

    private data class Found(val objects: List<ResourceRow>, val hits: List<ClusterHits>, val scope: SearchScope)

    /** [refused]: Enter ran this line and it was a selector the server would refuse; a keystroke clears it. */
    private data class Line(val text: String, val caret: Int, val refused: Boolean = false, val typed: Int = 0)

    private data class Current(
        val line: Line,
        val context: PaletteContext,
        val suggestions: PaletteSuggestions,
        /** What the top row runs: the typed line, or the line with the best listed match filled in. */
        val command: String,
        val resolution: PaletteResolution,
    )

    companion object {
        /** How long the namespace list may take before the palette says it is loading. */
        const val LOADING_NOTICE_DELAY_MILLIS: Long = 400L

        /** How long Enter waits for the permission of a verb. Long enough for a review on a slow link, short for a tap. */
        val VERB_CHECK_TIMEOUT = 2.seconds

        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val MIN_SEARCH = 2

        /** How long the line must stay a search across clusters, or stay none, before the search starts or stops. */
        const val ACROSS_SETTLE_MILLIS: Long = 400L
        private val RUNNING = setOf(SearchStatus.WAITING, SearchStatus.SEARCHING)

        /** The field keeps to it too, so what it shows is what the model has. */
        private const val KEY_INPUT = "palette.input"
        private const val KEY_CARET = "palette.caret"
        private const val KEY_REQUEST = "palette.request"
        private const val KEY_SCOPE = "palette.scope"
    }
}

/** What the palette takes of [text], for its field and its ViewModel. */
internal fun cleanInput(text: String): String = text.take(MAX_INPUT)

internal const val MAX_INPUT = 512
