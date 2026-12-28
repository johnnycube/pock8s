package io.github.johnnycube.pock8s.feature.resources

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.action.OfferedActions
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.drill.DrillRules
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.FilterLine
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.LabelSelectorParse
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.domain.model.QuickFilters
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.RowView
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.usecase.browse.DrillResolution
import io.github.johnnycube.pock8s.domain.usecase.browse.NamespaceTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolveDrill
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescribedList
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedList
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.FailurePrompt
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ActionFlow
import io.github.johnnycube.pock8s.ui.action.ActionSteps
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import io.github.johnnycube.pock8s.ui.time.ageTicker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What a list route carries, plus the cluster's short code for the action sheet header. */
data class ResourceListArgs(
    val cluster: ClusterId,
    val kind: GroupKind,
    val scope: NamespaceScope,
    val filter: ListFilter? = null,
    val fieldSelector: String? = null,
    val ownerUid: String? = null,
    val clusterLabel: String? = null,
    /** A label selector the user filtered the list by ([Route.ResourceList.labelFilter]). */
    val labelFilter: LabelSelector? = null,
) {
    /** A link opened the list for what belongs to one object: a workload's pods, a node's pods, a CronJob's jobs. */
    val ofOneObject: Boolean get() = filter is ListFilter.Label || fieldSelector != null || ownerUid != null

    /** The route this list is shown for, to find it on the stack. */
    val route: Route.ResourceList get() = Route.ResourceList(cluster, kind, scope, filter, fieldSelector, ownerUid, labelFilter)

    companion object {
        fun of(route: Route.ResourceList, clusterLabel: String? = null): ResourceListArgs = ResourceListArgs(
            route.cluster,
            route.kind,
            route.scope,
            route.filter,
            route.fieldSelector,
            route.ownerUid,
            clusterLabel,
            route.labelFilter,
        )
    }
}

/**
 * The generic list of any kind: the live server Table, the persisted sort and filters of this kind, drill-down and the
 * read-only action sheet.
 *
 * Filtering and sorting run on [computation] for every watch event, so the main thread only lays out rows. The label
 * filter is the one filter that goes to the server. It is part of the route: a selector typed in the filter field
 * becomes the route's label filter through the [Navigator], as a tapped label does, so the list with it is a new list
 * that Back leaves first; the text filter and the quick filters stay per kind in the list prefs. Ages are joined last
 * from [ages], so a ticking "since" label never rebuilds rows; the ages in the rows follow [now], which is no part of
 * [state], so a second never composes the list. [scope] is the usual `viewModelScope`; screen tests pass one that does
 * not need the UI thread their test body blocks.
 *
 * A failure only the user can resolve opens the login or the server trust once ([FailurePrompt]); the list itself
 * comes back without a retry when the session is renewed (after the login, a consent, a pin or an unlock).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ResourceListViewModel(
    private val args: ResourceListArgs,
    observeDescribedList: ObserveDescribedList,
    private val observeListPrefs: ObserveListPrefs,
    private val saveListPrefs: SaveListPrefs,
    observeListTextChanges: ObserveListTextChanges,
    private val resolveDrill: ResolveDrill,
    private val switchNamespace: SwitchNamespace,
    private val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    private val navigator: Navigator,
    private val actionSteps: ActionSteps,
    private val access: ActionAccess = ActionAccess.Unknown,
    clock: Clock = Clock.System,
    ages: Flow<Instant> = ageTicker(clock),
    computation: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** Node and pod usage from metrics-server; null where none is wired, and then rows show none. */
    usageFeed: UsageFeed? = null,
    /** The clock the ages in the rows run by. */
    seconds: Flow<Instant> = ageTicker(clock, period = 1.seconds),
    /** The cluster's short code, followed as the cluster list loads and changes; null while it is not known. */
    clusterCode: Flow<String?> = flowOf(args.clusterLabel),
) : ViewModel(scope) {
    private data class Ui(
        val draft: String? = null,
        /** The last change of the filter field that [draft] knows of. */
        val typed: Int = 0,
        val sheet: ActionSheetModel? = null,
        val message: ListMessage? = null,
        val problem: SelectorProblem? = null,
        /** The notice of a lost sort was dismissed: it is said once per list. */
        val lostSortSeen: Boolean = false,
        /** The notice that the descriptors could not be loaded was dismissed: also once per list. */
        val descriptorsFailedSeen: Boolean = false,
    )

    private val prefs: StateFlow<ListPrefs?> =
        observeListPrefs(args.cluster, args.kind).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The text filter the route opened the list with, in place of the saved one; without a [text] it has none. */
    private class RouteText(val text: ListFilter.Text?)

    /**
     * A text filter that came with the route (palette `po /crash`), or none for a list that a link opened for what belongs to
     * one object: the text saved for the kind would hide some of it. Neither is saved until the user edits the filter.
     */
    private val routeText = MutableStateFlow(
        (args.filter as? ListFilter.Text)?.let(::RouteText) ?: RouteText(null).takeIf { args.ofOneObject },
    )
    private val hold = MutableStateFlow(false)
    private val retries = MutableStateFlow(0)
    private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val prompt = FailurePrompt(navigator)
    private val ui = MutableStateFlow(Ui())

    /** The standard actions started from the sheet; Check after an unknown outcome opens the object's detail. */
    private val actionFlow = ActionFlow(args.cluster, actionSteps, viewModelScope, onCheck = { ref ->
        navigator.drill(Route.from(NavTarget.Detail(args.cluster, ref, DetailTab.OVERVIEW)))
    })
    private val table = MutableStateFlow<ResourceTable?>(null)
    private var heldKeys: List<String> = emptyList()

    /** The namespaces the list covers: of a kind without namespaces the cluster, whatever namespace it was opened from. */
    private var covered: NamespaceScope = if (args.kind in GroupKind.CLUSTER_KINDS) NamespaceScope.ClusterWide else args.scope

    /** The interval of a list that cannot be watched, kept between its Ready states ([build]). */
    private var refreshEvery: Duration? = null

    /** The list's own saves, one at a time and in order, so the store ends with the last text typed. */
    private val saves = Mutex()

    init {
        // The palette's `/text` on this list: stored already; the field shows it, and it outlasts any own save still
        // waiting, which would otherwise store an older text after it.
        viewModelScope.launch {
            observeListTextChanges(args.cluster, args.kind).collect { text ->
                routeText.value = null
                ui.update { it.copy(draft = draftOf(text), problem = null) }
                savePrefs { it.copy(text = text) }
            }
        }
    }

    /**
     * Each new collection starts with Loading, also when the list only comes back on screen. After values that says nothing
     * new: they stay until the read answers, so neither the order nor the headers change in between. What says that there
     * are no values takes them away.
     */
    private fun keepingLastUsage(states: Flow<UsageState>): Flow<UsageState> {
        var last: UsageState? = null
        return states.filterNot { it is UsageState.Loading && last is UsageState.Ready }.onEach { last = it }
    }

    private val routeSelector: String? = (args.filter as? ListFilter.Label)?.selector

    /** The list with its descriptor's comfort, read on [computation] like everything else per watch event. */
    private val listStates: Flow<DescribedList> = retries.flatMapLatest { retry ->
        val labels = listOfNotNull(routeSelector, args.labelFilter?.text).joinToString(",").ifEmpty { null }
        observeDescribedList(
            args.cluster,
            ListQuery(args.kind, args.scope, Selectors(labels, args.fieldSelector), args.ownerUid),
            // A Retry's list sends a refresh when it is collected: a list that cannot be watched and could not be
            // reached is listed again at once, not at the interval. Sent by the new collection itself, the restart of
            // the old one cannot drop it.
            if (retry == 0) refreshes else refreshes.onStart { emit(Unit) },
        )
    }.let(::keepingLostRows)

    /**
     * A Retry collects the list anew, and the new collection knows nothing of the rows the old one still showed: while it
     * runs and when it fails too, the last known rows stay, with the time the cluster stopped answering.
     */
    private fun keepingLostRows(lists: Flow<DescribedList>): Flow<DescribedList> = flow {
        var lost: Pair<DescribedList, ListState.Unreachable>? = null
        lists.collect { list ->
            val state = list.state
            val kept = lost
            emit(
                when {
                    state is ListState.Unreachable && state.stale != null -> list.also { lost = it to state }
                    kept != null && state is ListState.Unreachable -> {
                        val since = minOf(kept.second.since, state.since)
                        kept.first.copy(state = state.copy(stale = kept.second.stale, since = since))
                    }
                    kept != null && state is ListState.Syncing && state.previous == null ->
                        kept.first.copy(state = ListState.Syncing(kept.second.stale))
                    state is ListState.Syncing -> list
                    else -> list.also { lost = null }
                },
            )
        }
    }

    /**
     * Usage of the nodes or of the pods in the list's namespace, or null where there is none. It is part of [state],
     * so it is read only while the list is on screen and stops five seconds after it is no longer collected. Shared, as a
     * list sorted by usage reads it twice.
     */
    private val sharedUsage: Flow<UsageState>? = usageTargetOf(args)?.let { target -> usageFeed?.invoke(args.cluster, target) }
        ?.let(::keepingLastUsage)
        ?.shareIn(viewModelScope, SharingStarted.WhileSubscribed(), replay = 1)

    /** The usage the rows are sorted by; null while they are sorted by something else, so a read then builds no rows. */
    private val sortUsage: Flow<UsageState?> = prefs.filterNotNull().map { SortKey.isUsage(it.sort.key) }.distinctUntilChanged()
        .flatMapLatest { byUsage -> sharedUsage?.takeIf { byUsage } ?: flowOf(null) }
        .distinctUntilChanged()

    private val core: Flow<ResourceListState> = combine(
        listStates,
        prefs.filterNotNull(),
        routeText,
        hold,
        sortUsage,
    ) { list, prefs, text, held, usage ->
        build(list, prefs, text, held, usage)
    }.flowOn(computation).onEach { follow(it.phase) }

    val state: StateFlow<ResourceListState> = combine(
        core,
        ui,
        ages,
        actionFlow.state,
        sharedUsage ?: flowOf(null),
    ) { core, ui, now, action, usage ->
        core.copy(
            now = now,
            // Of a list sorted by usage the very read its rows and its header are of, never one ahead of them.
            usage = core.usage ?: usage,
            sheet = ui.sheet,
            action = action,
            message = ui.message ?: notice(core, ui),
            filter = core.filter.copy(draft = ui.draft ?: core.filter.draft, typed = ui.typed, selectorProblem = ui.problem),
        )
    }.combine(clusterCode) { shown, code ->
        shown.copy(cluster = code, sheet = shown.sheet?.copy(cluster = code))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialState())

    /** One clock for all ages of the list, a second at a time. It runs only while the screen collects it. */
    val now: StateFlow<Instant> = seconds.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), clock.now())

    private fun usageTargetOf(args: ResourceListArgs): UsageTarget? = when (args.kind) {
        GroupKind.NODE -> UsageTarget.Nodes
        GroupKind.POD -> UsageTarget.Pods((args.scope as? NamespaceScope.Named)?.name)
        else -> null
    }

    fun onIntent(intent: ListIntent) {
        when (intent) {
            is ListIntent.FilterChanged -> filterChanged(intent.text, intent.edit)
            ListIntent.FilterSubmitted -> submitFilter()
            ListIntent.RemoveTextFilter -> {
                routeText.value = null
                ui.update { it.copy(draft = "", problem = null) }
                savePrefs { it.copy(text = null) }
            }
            ListIntent.RemoveLabelFilter -> dropLabelFilter()
            is ListIntent.ToggleQuickFilter -> savePrefs { prefs ->
                val filters = prefs.quickFilters
                val quick = if (intent.filter in filters) filters - intent.filter else filters + intent.filter
                prefs.copy(quickFilters = quick)
            }
            ListIntent.ClearFilters -> {
                routeText.value = null
                ui.update { it.copy(draft = "", problem = null) }
                savePrefs { it.copy(text = null, quickFilters = emptySet()) }
                dropLabelFilter()
            }
            is ListIntent.SortBy -> savePrefs { prefs ->
                // The order on screen: by name while a sort by usage waits for values.
                val waits = SortKey.isUsage(prefs.sort.key) && state.value.usage !is UsageState.Ready
                val current = if (waits) SortOrder() else prefs.sort
                val next = if (current.key == intent.key) {
                    current.copy(descending = !current.descending)
                } else {
                    SortOrder(intent.key, descending = SortKey.isUsage(intent.key))
                }
                prefs.copy(sort = next)
            }
            is ListIntent.Drill -> drill(intent.key)
            is ListIntent.OpenDetail -> openDetail(intent.key, DetailTab.OVERVIEW)
            is ListIntent.ShowActions -> showActions(intent.key)
            ListIntent.DismissActions -> ui.update { it.copy(sheet = null) }
            is ListIntent.Read -> {
                ui.update { it.copy(sheet = null) }
                when (intent.action) {
                    ReadAction.DETAILS -> openDetail(intent.key, DetailTab.OVERVIEW)
                    ReadAction.DRILL -> drill(intent.key)
                    ReadAction.LOGS -> openLogs(intent.key)
                    ReadAction.YAML -> openDetail(intent.key, DetailTab.YAML)
                    ReadAction.EVENTS -> openDetail(intent.key, DetailTab.EVENTS)
                }
            }
            is ListIntent.Act -> {
                val row = state.value.rows.firstOrNull { it.key == intent.key }
                // Only what the sheet offers enabled: not while the access review is pending, not what it denies.
                val sheet = ui.value.sheet
                val enabled = sheet?.row?.key == intent.key && sheet.writes.any { it.action == intent.action && it.enabled }
                ui.update { it.copy(sheet = null) }
                if (enabled) {
                    row?.let {
                        val action = intent.action
                        if (action == null) navigator.drill(Route.Edit(args.cluster, it.ref)) else actionFlow.start(it.ref, action)
                    }
                }
            }
            is ListIntent.Action -> actionFlow.onEvent(intent.event)
            is ListIntent.OnScreen -> actionFlow.onScreen(intent.shown)
            ListIntent.NameCopied -> ui.update { it.copy(sheet = null, message = ListMessage.NameCopied) }
            is ListIntent.HoldOrder -> hold.value = intent.held
            // Collects the list again: the port lists a failed list anew, and the new collection refreshes the rest.
            ListIntent.Retry -> retries.update { it + 1 }
            ListIntent.Refresh -> refreshes.tryEmit(Unit)
            ListIntent.Resolve -> (state.value.phase as? ListPhase.Failed)?.let { resolve(it.failure) }
            ListIntent.DismissMessage -> {
                val shown = state.value.message
                ui.update {
                    it.copy(
                        message = null,
                        lostSortSeen = it.lostSortSeen || (it.message == null && shown is ListMessage.SortLost),
                        descriptorsFailedSeen =
                        it.descriptorsFailedSeen || (it.message == null && shown == ListMessage.DescriptorsNotLoaded),
                    )
                }
            }
            ListIntent.ApplyYaml -> if (args.cluster.isDemo) {
                ui.update { it.copy(message = ListMessage.NoApplyInDemo) }
            } else {
                navigator.drill(Route.Apply(args.cluster, (args.scope as? NamespaceScope.Named)?.name))
            }
            is ListIntent.ApplyHere -> {
                val sheet = ui.value.sheet
                ui.update { it.copy(sheet = null) }
                if (sheet != null && sheet.row.key == intent.key &&
                    sheet.applyHereEnabled
                ) {
                    navigator.drill(Route.Apply(args.cluster, sheet.row.ref.name))
                }
            }
        }
    }

    private fun follow(phase: ListPhase) {
        when (phase) {
            is ListPhase.Failed -> prompt.failed(args.cluster, phase.failure)
            ListPhase.Ready -> prompt.recovered()
            else -> Unit
        }
    }

    /** The login or server trust screen, or local network access in place; the list reconnects by itself after it. */
    private fun resolve(failure: KubeFailure) {
        if (failure.resolution == FailureResolution.LOCAL_NETWORK) {
            viewModelScope.launch { requestLocalNetworkAccess(args.cluster) }
        } else {
            Route.resolving(args.cluster, failure)?.let(navigator::drill)
        }
    }

    /**
     * The label filter is part of the route, so the stack drops it ([DrillStack.withoutLabelFilter]): on top that is what
     * Back does, and beside a detail the list is unfiltered where it is and the detail stays.
     */
    private fun dropLabelFilter() {
        if (args.labelFilter != null) navigator.setLabelFilter(args.route, null)
    }

    private fun initialState(): ResourceListState = ResourceListState(
        clusterId = args.cluster,
        kindLabel = args.kind.likelyPlural,
        scope = covered,
        filter = FilterModel(
            routeSelector = routeSelector,
            fieldSelector = args.fieldSelector,
            labelFilter = args.labelFilter,
            offered = QuickFilters(args.kind, table = null).offered,
        ),
        cluster = args.clusterLabel,
    )

    private fun build(
        described: DescribedList,
        prefs: ListPrefs,
        routeText: RouteText?,
        held: Boolean,
        usage: UsageState?,
    ): ResourceListState {
        val values = (usage as? UsageState.Ready)?.usage
        val list = described.state
        val (phase, listed, refreshing) = when (list) {
            is ListState.Syncing -> Triple(ListPhase.Syncing, list.previous, list.previous != null)
            is ListState.Ready -> Triple(ListPhase.Ready, list.table, false)
            is ListState.Forbidden -> Triple(ListPhase.Forbidden(list.failure), null, false)
            is ListState.Unreachable -> Triple(ListPhase.Unreachable(list.since, list.cause, list.reconnecting), list.stale, false)
            is ListState.Failed -> Triple(ListPhase.Failed(list.failure), null, false)
        }
        val shown = listed?.withHealthOfKind()
        table.value = shown
        // The note of a list that cannot be watched stays while its refresh runs and while the cluster cannot be reached,
        // so the rows do not jump on every Refresh; a failure in place of the rows takes it away.
        refreshEvery = when (list) {
            is ListState.Ready -> list.refreshEvery
            is ListState.Syncing, is ListState.Unreachable -> refreshEvery
            is ListState.Forbidden, is ListState.Failed -> null
        }
        val text = if (routeText != null) routeText.text else prefs.text
        // A saved sort by a column this table lacks sorts by name and says so. Judged on any table shown, a syncing or
        // stale one too, so the order and the note do not flicker while the list reconnects; only once the descriptors
        // are loaded, so a column that is only late is not called lost.
        val sortKey = prefs.sort.key
        // Across all namespaces each row names its own; in a list of one the header does.
        val namespaces = args.scope == NamespaceScope.All && shown?.type?.namespaced == true
        val lost = (sortKey as? SortKey.Column)?.takeIf {
            it != SortKey.Namespace && !SortKey.isUsage(it) && described.catalogLoaded && shown != null && shown.columnIndex(it.name) < 0
        }
        val sort = when {
            lost != null -> SortOrder()
            // Without values the rows are by name, and the header says so; the choice stays for when there are some. No
            // column was lost, so nothing more is said.
            SortKey.isUsage(sortKey) && values == null -> SortOrder()
            // A saved sort by namespace waits for the next list across all of them; within one namespace it is by name.
            sortKey == SortKey.Namespace && shown != null && !namespaces -> prefs.sort.copy(key = SortKey.Name)
            else -> prefs.sort
        }
        val visible = shown?.let { RowView.apply(it, prefs.copy(text = text, sort = sort), namespaces, values) }.orEmpty()
        var rows = shown?.let { RowModels.build(it, visible, namespaces) }.orEmpty()
        if (held) rows = RowOrder.hold(heldKeys, rows)
        heldKeys = rows.map { it.key }
        val filters = QuickFilters(args.kind, shown)
        val type = shown?.type
        if (type != null) covered = NamespaceScope.effective(type, args.scope)
        return ResourceListState(
            clusterId = args.cluster,
            // An aggregated API names its kinds itself, and the label goes into sentences and descriptions as it is.
            kindLabel = type?.plural?.let(::spokenName) ?: args.kind.likelyPlural,
            scope = covered,
            phase = phase,
            refreshing = refreshing,
            refreshEvery = refreshEvery,
            columns = shown?.let { RowModels.columns(it, namespaces) }.orEmpty(),
            rows = rows,
            totalRows = shown?.rows?.size ?: 0,
            sort = sort,
            filter = FilterModel(
                draft = draftOf(text),
                text = text?.pattern,
                inverse = text?.inverse ?: false,
                routeSelector = routeSelector,
                fieldSelector = args.fieldSelector,
                labelFilter = args.labelFilter,
                quick = prefs.quickFilters intersect filters.offered,
                offered = filters.offered,
                failing = filters.count(QuickFilter.FAILING),
                warnings = filters.count(QuickFilter.WARNINGS),
            ),
            drills = type?.let { DrillRules.hasInfoZone(DrillRules.resolve(it.group, it.kind, hasScaleSelector = it.hasScale)) } ?: false,
            health = shown?.rows?.let { all -> all.isEmpty() || all.any { it.health.judged } } ?: true,
            cluster = args.clusterLabel,
            comfort = described.comfort,
            unread = described.unread,
            lostSort = lost?.name?.let(TableColumn::nameOf),
            descriptorsFailed = described.catalogFailed,
            usage = usage,
        )
    }

    /** The list's own notices, one at a time and each once: a lost sort first, then descriptors that did not load. */
    private fun notice(core: ResourceListState, ui: Ui): ListMessage? =
        core.lostSort?.takeUnless { ui.lostSortSeen }?.let(ListMessage::SortLost)
            ?: ListMessage.DescriptorsNotLoaded.takeIf { core.descriptorsFailed && !ui.descriptorsFailedSeen }

    private fun draftOf(text: ListFilter.Text?): String = text?.let { if (it.inverse) "!${it.pattern}" else it.pattern }.orEmpty()

    /** Text filters as it is typed; a line with `-l` waits for Enter, because half a selector is not one. */
    private fun filterChanged(text: String, edit: Int) {
        ui.update { it.copy(draft = text, typed = maxOf(it.typed, edit), problem = null) }
        if (FilterLine.hasSelector(text)) return
        applyText(text)
    }

    private fun applyText(text: String) {
        routeText.value = null
        val inverse = text.startsWith("!")
        val pattern = if (inverse) text.drop(1) else text
        savePrefs { it.copy(text = pattern.takeIf { p -> p.isNotBlank() }?.let { p -> ListFilter.Text(p, inverse) }) }
    }

    /**
     * Enter: the `-l` part becomes the route's label filter, the same as a tapped label, and the rest of the line the
     * text filter. A refused selector stays in the field with its reason, and nothing of the line is applied.
     */
    private fun submitFilter() {
        val draft = ui.value.draft ?: return
        val line = FilterLine.parse(draft)
        when (val selector = line.selector) {
            null -> return
            is LabelSelectorParse.Invalid -> ui.update { it.copy(problem = selector.problem) }
            is LabelSelectorParse.Valid -> {
                ui.update { it.copy(draft = line.text, problem = null) }
                applyText(line.text)
                navigator.setLabelFilter(args.route, selector.selector)
            }
        }
    }

    /** Each change applies to what the store holds once the saves before it are done, so none is lost or reordered. */
    private fun savePrefs(change: (ListPrefs) -> ListPrefs) {
        viewModelScope.launch {
            saves.withLock {
                val stored = observeListPrefs(args.cluster, args.kind).first()
                saveListPrefs(args.cluster, args.kind, change(stored))
            }
        }
    }

    private fun drill(key: String) {
        val shown = table.value ?: return
        val row = shown.rows.firstOrNull { it.key.value == key } ?: return
        viewModelScope.launch {
            when (val resolved = resolveDrill(args.cluster, shown.type, row)) {
                is Outcome.Failure -> ui.update { it.copy(message = ListMessage.DrillFailed(resolved.failure)) }
                is Outcome.Success -> when (val resolution = resolved.value) {
                    is DrillResolution.Navigate -> navigator.drill(Route.from(resolution.target))
                    // The shell follows the browse context and replaces the list in place: no back stack entry.
                    is DrillResolution.ChangeContext -> resolution.context.namespace?.let {
                        switchNamespace(args.cluster, NamespaceTarget.To(it))
                    }
                }
            }
        }
    }

    private fun openDetail(key: String, tab: DetailTab) {
        val row = table.value?.rows?.firstOrNull { it.key.value == key } ?: return
        navigator.drill(Route.from(NavTarget.Detail(args.cluster, row.ref, tab)))
    }

    private fun openLogs(key: String) {
        val row = table.value?.rows?.firstOrNull { it.key.value == key } ?: return
        val target = LogTarget.of(row.ref) ?: return
        navigator.drill(Route.Logs(args.cluster, target))
    }

    private fun showActions(key: String) {
        val shown = table.value ?: return
        val row = state.value.rows.firstOrNull { it.key == key } ?: return
        // The questions name the object: a permission granted by `resourceNames` holds for it alone.
        val offered = OfferedActions.of(shown.type, row.ref.name)
        // Edit YAML saves with an update of the whole object. Only a kind whose discovery lists `update` is offered the
        // YAML edit.
        val edit = if (shown.type.canUpdate) ActionPermissions.of(ActionVerb.UPDATE, shown.type, row.ref.name) else null
        val logs = LogTarget.of(row.ref)?.let { LogsActionModel() }
        // What the object read says is offered; both answers update the sheet, in either order.
        var read: Set<StandardAction>? = null
        ui.update {
            it.copy(
                sheet = ActionSheetModel(
                    row,
                    state.value.cluster,
                    state.value.drills,
                    writeModels(
                        offered.map { action -> WriteActionModel(action.action, checked = false) },
                        edit?.let { WriteActionModel(null, checked = false) },
                    ),
                    logs = logs,
                    checking = true,
                    demo = args.cluster.isDemo,
                ),
            )
        }
        viewModelScope.launch {
            // At once, not one after another: on a cluster whose rules review is incomplete each is a review of its own.
            suspend fun missing(query: AccessQuery) = (access.check(row.ref.namespace, query) as? AccessAnswer.Denied)?.missing
            val (answered, logsAnswer) = coroutineScope {
                val answers = offered.map { action -> async { WriteActionModel(action.action, missing(action.permission)) } }
                val editAnswer = edit?.let { async { WriteActionModel(null, missing(it)) } }
                val logAnswer = logs?.let { async { LogsActionModel(missing(ActionPermissions.logs(row.ref))) } }
                writeModels(answers.awaitAll(), editAnswer?.await()) to logAnswer?.await()
            }
            updateSheet(key) { it.copy(writes = answered.offeredNow(read), logs = logsAnswer, checking = false) }
        }
        // A node, a deployment or a CronJob is read, so the sheet offers cordon or uncordon, not both. Until the object
        // is in, both are listed; the action reads it again before it plans, so a stale choice is refused there.
        if (row.ref.kind in TOGGLED) {
            viewModelScope.launch {
                val detail = (actionSteps.read(args.cluster, row.ref) as? ObjectState.Ready)?.detail ?: return@launch
                read = OfferedActions.of(shown.type, row.ref.name, detail).map { it.action }.toSet()
                updateSheet(key) { sheet -> sheet.copy(writes = sheet.writes.offeredNow(read)) }
            }
        }
    }

    private fun List<WriteActionModel>.offeredNow(offered: Set<StandardAction>?): List<WriteActionModel> =
        if (offered == null) this else filter { it.action == null || it.action in offered }

    private fun updateSheet(key: String, change: (ActionSheetModel) -> ActionSheetModel) = ui.update { current ->
        val sheet = current.sheet
        if (sheet?.row?.key == key) current.copy(sheet = change(sheet)) else current
    }

    /** The standard actions in the domain's order, with the YAML edit before delete, which comes last. */
    private fun writeModels(standard: List<WriteActionModel>, edit: WriteActionModel?): List<WriteActionModel> =
        standard.filter { it.action != StandardAction.DELETE } + listOfNotNull(edit) +
            standard.filter { it.action == StandardAction.DELETE }

    /**
     * Cluster and kind of this list. A namespace switch replaces the list's route and this ViewModel; the new list keeps
     * the old rows on screen, dimmed, only when this key matches (`ResourceListRoute`).
     */
    internal val handoffKey: Any get() = args.cluster to args.kind

    private companion object {
        /** Keeps the watch through a rotation or a short trip to another app. */
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** Kinds whose actions depend on a field of the object: pause or resume, cordon or uncordon, suspend or resume. */
        val TOGGLED = setOf(GroupKind.DEPLOYMENT, GroupKind.NODE, GroupKind.CRON_JOB)
    }
}

/** Sort keys every kind has, offered in the sort menu next to the server columns. */
internal val BuiltInSortKeys: List<SortKey> = listOf(SortKey.Name, SortKey.Age, SortKey.Health)
