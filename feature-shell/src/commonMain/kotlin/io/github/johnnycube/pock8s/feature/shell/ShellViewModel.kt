package io.github.johnnycube.pock8s.feature.shell

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterOpenMatch
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.RequestedServer
import io.github.johnnycube.pock8s.domain.usecase.browse.ClusterTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.KindTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.NamespaceTarget
import io.github.johnnycube.pock8s.domain.usecase.write.WindowRequest
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContent
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContents
import io.github.johnnycube.pock8s.navigation.ClusterRoute
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextBarState
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.context.Crumb
import io.github.johnnycube.pock8s.ui.context.KindBadge
import io.github.johnnycube.pock8s.ui.context.RailState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration

/**
 * State of the adaptive shell: the three context values, the pickers, the palette's open state and the drill stack.
 *
 * App-scoped (decision 0001): one instance follows whichever cluster is active through `flatMapLatest`, so switching
 * clusters never recreates it and rotation keeps it. What must survive process death (the stack, the open picker,
 * the open palette) lives in the [SavedStateHandle]; everything else is re-derived from the use cases.
 *
 * The shell owns one rule the spec states for every way of switching: a context change replaces the list in place
 * and returns to the list root for the new context, whether it came from a chip, the rail, a key or the palette.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShellViewModel(
    private val savedState: SavedStateHandle,
    private val useCases: ShellUseCases,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val navigatorImpl = ShellNavigator(savedState)

    /** The navigator features drill with. The palette gets this one, so there is one stack. */
    val navigator: Navigator get() = navigatorImpl

    private val openPicker = MutableStateFlow(
        savedState.get<String>(KEY_PICKER)?.let { name -> ContextSlot.entries.firstOrNull { it.name == name } },
    )
    private val palette = MutableStateFlow(
        savedState.get<Long>(KEY_PALETTE)?.let { PaletteRequest(it, savedState.get<String>(KEY_PREFILL).orEmpty()) },
    )
    private val notice = MutableStateFlow<ShellNotice?>(null)

    /** Never in the saved state: a request is gone with the process, and so is what the shell asked about it. */
    private val openCluster = MutableStateFlow<OpenClusterPrompt?>(null)

    /** The cluster a request opened without a question, for the notice bar; in memory only, as [openCluster]. */
    private val openedByRequest = MutableStateFlow<ClusterBadge?>(null)

    /** Whether the shell is on the screen ([ShellIntent.ShellOnScreen]); a request waits until it is. */
    private val onScreen = MutableStateFlow(false)

    /** The list of the context as the observer in `init` last saw it, to tell whether a change is still on its way. */
    private var contextList: Route.ResourceList? = null

    /** The list of a context change that [openObject] made and the observer has not seen yet. Good for one change. */
    private var opening: Route.ResourceList? = null

    private val sharing = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS)

    private val browse: StateFlow<BrowseContext?> = useCases.observeBrowseContext().stateIn(scope, sharing, null)
    private val loaded: Flow<Boolean> = useCases.observeBrowseContext().map { true }.onStart { emit(false) }.distinctUntilChanged()
    private val clusters: Flow<List<ClusterConfig>> = useCases.observeClusters().shareIn(scope, sharing, replay = 1)

    /** Open write windows and the time they have left, per second; for the countdown in the cluster chip. */
    private val windows: Flow<Map<ClusterId, Duration>> = useCases.observeWriteWindows()
        .onStart { emit(emptyMap()) }
        .shareIn(scope, sharing, replay = 1)

    /** Forwards that connect or run: the activity button's count, so a forward in the background is never out of sight. */
    private val runningForwards: Flow<Int> =
        useCases.observePortForwards().map { all -> all.count { it.running } }.distinctUntilChanged()

    private val clustersAndWindows: Flow<Triple<List<ClusterConfig>, Map<ClusterId, Duration>, Int>> =
        combine(clusters.onStart { emit(emptyList()) }, windows, runningForwards) { all, open, running -> Triple(all, open, running) }

    private val kinds: Flow<KindsState?> = browse
        .map { context -> context?.let { it.cluster.id to it.namespace } }
        .distinctUntilChanged()
        .flatMapLatest { key -> key?.let { (cluster, namespace) -> useCases.observeKinds(cluster, namespace) } ?: flowOf(null) }
        .onStart { emit(null) }
        .shareIn(scope, sharing, replay = 1)

    private val kindHistory: Flow<PickerHistory> = browse
        .map { it?.cluster?.id }
        .distinctUntilChanged()
        .flatMapLatest { cluster -> cluster?.let { useCases.observeHistory(it, HistoryType.KIND) } ?: flowOf(PickerHistory()) }
        .onStart { emit(PickerHistory()) }

    private val pickerContent: Flow<PickerContent?> = openPicker.flatMapLatest { slot ->
        when (slot) {
            null -> flowOf(null)
            ContextSlot.CLUSTER -> combine(clusters, browse, windows) { all, context, open ->
                PickerContents.clusters(all, context?.cluster?.id, context?.previousCluster, open)
            }
            ContextSlot.NAMESPACE -> browse.map { it?.cluster?.id }.distinctUntilChanged().flatMapLatest { cluster ->
                if (cluster == null) {
                    flowOf(PickerContents.namespaces(null))
                } else {
                    useCases.observeNamespaces(cluster).map(PickerContents::namespaces)
                }
            }.onStart { emit(PickerContents.namespaces(null)) }.withAccess()
            ContextSlot.KIND -> combine(kinds, kindHistory, browse) { state, history, context ->
                PickerContents.kinds(state, history, context?.kind, context?.previousKind)
            }.withAccess()
        }
    }

    /** The namespace and kind pickers lead to My Access of the context they change. */
    private fun Flow<PickerContent>.withAccess(): Flow<PickerContent> =
        combine(this, browse) { content, context -> content.copy(accessNamespace = context?.accessNamespace) }

    private val chrome: Flow<Chrome> = combine(browse, clustersAndWindows, kinds, kindHistory, navigatorImpl.stack) {
            context,
            (all, open, running),
            kindsState,
            history,
            stack,
        ->
        chromeOf(context, all, open, (kindsState as? KindsState.Ready)?.catalog, history, stack, running)
    }

    private val messages: Flow<Messages> = combine(notice, openCluster, openedByRequest, ::Messages)

    val state: StateFlow<ShellState> = combine(
        chrome,
        loaded,
        pickerContent,
        palette,
        messages,
    ) { chrome, ready, picker, palette, messages ->
        ShellState(
            ready = ready,
            bar = chrome.bar,
            rail = chrome.rail,
            clusters = chrome.clusters,
            stack = chrome.stack,
            picker = picker,
            palette = palette,
            notice = messages.notice,
            openCluster = messages.openCluster,
            openedByRequest = messages.openedByRequest,
        )
    }.stateIn(scope, sharing, ShellState(stack = navigatorImpl.stack.value))

    /**
     * The confirmed writes whose screen is not on the display. Apart from [state]: a countdown moves ten times a second.
     * What was sent to a cluster that was removed since is nobody's any more, as its row on Home is.
     */
    val writes: StateFlow<List<LeftWrites>> = combine(useCases.writes.left, clusters) { left, known ->
        left.filter { write -> known.any { it.id == write.cluster } }
    }.stateIn(scope, sharing, emptyList())

    init {
        // Every context change after the first emission returns to the list root of the new context. The first emission
        // is the restored state, which must not throw away a restored drill stack.
        // The one exception is a change that opening an object made (openObject): the object is what was asked for.
        scope.launch {
            var restored = true
            useCases.observeBrowseContext().map { context -> context?.let(::listRoute) }.distinctUntilChanged().collect { route ->
                val opened = opening
                opening = null
                contextList = route
                when {
                    restored -> restored = false
                    route == null -> navigatorImpl.reset(Route.Home)
                    route != opened -> navigatorImpl.navigate(route)
                }
            }
        }
        // Another app's request to open a cluster: looked for after every unlock and arrival while the shell is on the
        // screen; a lock drops what was asked and what was said.
        scope.launch {
            combine(useCases.observeClusterOpens(), onScreen, ::Pair).collect { (signal, shown) ->
                when {
                    signal.locked -> {
                        openCluster.value = null
                        openedByRequest.value = null
                    }
                    shown -> takeClusterOpen()
                }
            }
        }
        // A removed cluster takes its routes with it.
        scope.launch {
            useCases.observeClusters().map { list -> list.map { it.id }.toSet() }.distinctUntilChanged().collect { ids ->
                navigatorImpl.stack.value.routes.filterIsInstance<ClusterRoute>().map { it.cluster }.filter { it !in ids }.forEach {
                    navigatorImpl.forget(it)
                }
            }
        }
    }

    fun onIntent(intent: ShellIntent) {
        when (intent) {
            ShellIntent.GoHome -> {
                closeOverlays()
                navigatorImpl.navigate(Route.Home)
            }
            is ShellIntent.OpenPicker -> {
                setPalette(null)
                setPicker(intent.slot)
            }
            ShellIntent.ClosePicker -> setPicker(null)
            is ShellIntent.SelectCluster -> switch { useCases.switchCluster(ClusterTarget.To(intent.id)) }
            is ShellIntent.SelectClusterAt -> viewModelScope.launch {
                val target = useCases.observeClusters().first().getOrNull(intent.index) ?: return@launch
                onIntent(ShellIntent.SelectCluster(target.id))
            }
            is ShellIntent.SelectNamespace -> switchInCluster { useCases.switchNamespace(it, NamespaceTarget.To(intent.scope)) }
            is ShellIntent.SelectKind -> switchInCluster { cluster -> useCases.switchKind(cluster, KindTarget.To(intent.kind)) }
            is ShellIntent.Previous -> previous(intent.slot)
            is ShellIntent.ToggleFavourite -> viewModelScope.launch {
                val type = when (intent.slot) {
                    ContextSlot.NAMESPACE -> HistoryType.NAMESPACE
                    ContextSlot.KIND -> HistoryType.KIND
                    // A cluster's star is its pin, a property of the cluster, not an entry in a per-cluster history.
                    ContextSlot.CLUSTER -> {
                        useCases.pinCluster(ClusterId(intent.value), intent.favourite)
                        return@launch
                    }
                }
                val cluster = useCases.observeBrowseContext().first()?.cluster?.id ?: return@launch
                useCases.setFavourite(cluster, type, intent.value, intent.favourite)
            }
            is ShellIntent.OpenObject -> openObject(intent.cluster, intent.ref)
            is ShellIntent.OpenPalette -> {
                setPicker(null)
                setPalette(
                    PaletteRequest(id = (palette.value?.id ?: savedState.get<Long>(KEY_LAST_PALETTE) ?: 0L) + 1, prefill = intent.prefill),
                )
            }
            ShellIntent.ClosePalette -> setPalette(null)
            ShellIntent.OpenLogs -> openLogs()
            ShellIntent.OpenAccess -> openAccess()
            ShellIntent.OpenHelm -> openHelm()
            ShellIntent.Back -> back()
            is ShellIntent.PopTo -> navigatorImpl.popTo(intent.level)
            is ShellIntent.Navigate -> {
                closeOverlays()
                navigatorImpl.navigate(intent.route)
            }
            ShellIntent.DismissNotice -> {
                notice.value = null
                openedByRequest.value = null
            }
            ShellIntent.CopyRefused -> notice.value = ShellNotice.COPY_REFUSED
            is ShellIntent.Write -> useCases.writes.onEvent(intent.event)
            is ShellIntent.OpenWriteWindow -> viewModelScope.launch {
                when (useCases.requestWriteWindow(intent.cluster)) {
                    is WindowRequest.Opened -> setPicker(null)
                    // Backing out of the prompt is an answer, not a failure.
                    WindowRequest.Cancelled -> Unit
                    WindowRequest.ProofRejected, is WindowRequest.Failed -> notice.value = ShellNotice.WRITE_WINDOW_NOT_OPENED
                }
            }
            is ShellIntent.CloseWriteWindow -> useCases.closeWriteWindow(intent.cluster)
            is ShellIntent.OpenRequestedCluster -> {
                val offered = when (val prompt = openCluster.value) {
                    is OpenClusterPrompt.Question -> listOf(prompt.cluster)
                    is OpenClusterPrompt.Chooser -> prompt.clusters
                    is OpenClusterPrompt.NotFound, null -> emptyList()
                }
                if (offered.any { it.badge.id == intent.cluster }) openRequested(intent.cluster)
            }
            ShellIntent.DismissOpenCluster -> openCluster.value = null
            is ShellIntent.ShellOnScreen -> onScreen.value = intent.onScreen
        }
    }

    /**
     * Takes another app's request, if one waits, and answers it (spec, "Open from another app"): one match opens as a
     * tap on Home does, and the notice bar says so, only when the request brought a locked pock8s to the front and no
     * screen that holds input would close; otherwise it asks first. Several give the chooser; none says so and does
     * nothing else. A newer request replaces what was shown.
     */
    private suspend fun takeClusterOpen() {
        val answer = useCases.openRequestedCluster() ?: return
        val work = navigatorImpl.stack.value.routes.any { it.holdsInput }
        openedByRequest.value = null
        openCluster.value = when (val match = answer.match) {
            ClusterOpenMatch.NothingAsked -> return
            is ClusterOpenMatch.None -> OpenClusterPrompt.NotFound(match.servers.map { it.url })
            is ClusterOpenMatch.Several ->
                OpenClusterPrompt.Chooser(match.servers.map { it.url }, match.clusters.map(::choiceOf), work)
            is ClusterOpenMatch.One -> if (answer.askFirst || work) {
                OpenClusterPrompt.Question(choiceOf(match.cluster), work)
            } else {
                openRequested(match.cluster.id)
                openedByRequest.value = ShellBadges.cluster(match.cluster)
                return
            }
        }
    }

    private data class Messages(val notice: ShellNotice?, val openCluster: OpenClusterPrompt?, val openedByRequest: ClusterBadge?)

    private fun openRequested(cluster: ClusterId) {
        openCluster.value = null
        closeOverlays()
        onIntent(ShellIntent.SelectCluster(cluster))
    }

    private fun choiceOf(config: ClusterConfig) = OpenClusterChoice(
        badge = ShellBadges.cluster(config),
        server = RequestedServer.display(config.endpoint.server),
        credential = when (config.auth) {
            is AuthRef.Token -> CredentialKind.TOKEN
            is AuthRef.ClientCertificate -> CredentialKind.CERTIFICATE
            is AuthRef.Oidc -> CredentialKind.OIDC
            AuthRef.Anonymous -> CredentialKind.NONE
            is AuthRef.Unsupported -> CredentialKind.UNSUPPORTED
        },
    )

    private fun openLogs() {
        when (val top = navigatorImpl.stack.value.top) {
            is Route.Logs -> Unit
            is Route.Detail -> LogTarget.of(top.ref)?.let { navigatorImpl.drill(Route.Logs(top.cluster, it)) }
                ?: onIntent(ShellIntent.OpenPalette(prefill = LOGS_VERB))
            else -> onIntent(ShellIntent.OpenPalette(prefill = LOGS_VERB))
        }
    }

    /**
     * Home's feed: the context becomes the object's, and the object opens one level above Home, not above its list, so
     * one Back returns to the feed where the next object waits (spec, "Home across clusters": one tap opens the object).
     */
    private fun openObject(cluster: ClusterId, ref: ObjectRef) {
        closeOverlays()
        viewModelScope.launch {
            when (useCases.switchToObject(cluster, ref)) {
                is Outcome.Failure -> notice.value = ShellNotice.SWITCH_FAILED
                is Outcome.Success -> {
                    notice.value = null
                    val list = useCases.observeBrowseContext().first()?.let(::listRoute)
                    // The observer may see this change only after the object is open, and would then show the list instead.
                    if (list != contextList) opening = list
                    navigatorImpl.show(Route.Home, Route.Detail(cluster, ref))
                }
            }
        }
    }

    /** A level above what is shown, so Back returns to it; a second My Access replaces the first. */
    private fun openAccess() {
        closeOverlays()
        viewModelScope.launch {
            val context = useCases.observeBrowseContext().first() ?: return@launch
            val route = Route.Access(context.cluster.id, context.accessNamespace)
            val top = navigatorImpl.stack.value.top
            if (top == route) return@launch
            if (top is Route.Access) navigatorImpl.back()
            navigatorImpl.drill(route)
        }
    }

    /** The Helm releases of the context, a level above what is shown; a second list replaces the first. */
    private fun openHelm() {
        closeOverlays()
        viewModelScope.launch {
            val context = useCases.observeBrowseContext().first() ?: return@launch
            val route = Route.HelmReleases(context.cluster.id, context.namespace)
            val top = navigatorImpl.stack.value.top
            if (top == route) return@launch
            if (top is Route.HelmReleases) navigatorImpl.back()
            navigatorImpl.drill(route)
        }
    }

    /** True when the intent did something; false on Home with nothing open, where Back belongs to the platform. */
    fun back(): Boolean = when {
        openCluster.value != null -> true.also { openCluster.value = null }
        palette.value != null -> true.also { setPalette(null) }
        openPicker.value != null -> true.also { setPicker(null) }
        navigatorImpl.back() -> true
        navigatorImpl.stack.value.top != Route.Home -> true.also { navigatorImpl.navigate(Route.Home) }
        else -> false
    }

    private fun previous(slot: ContextSlot) = when (slot) {
        ContextSlot.CLUSTER -> switch(failure = ShellNotice.NO_PREVIOUS) { useCases.switchCluster(ClusterTarget.Previous) }
        ContextSlot.NAMESPACE -> switchInCluster(ShellNotice.NO_PREVIOUS) { useCases.switchNamespace(it, NamespaceTarget.Previous) }
        ContextSlot.KIND -> switchInCluster(ShellNotice.NO_PREVIOUS) { useCases.switchKind(it, KindTarget.Previous) }
    }

    private fun switchInCluster(
        failure: ShellNotice = ShellNotice.SWITCH_FAILED,
        block: suspend (ClusterId) -> Outcome<*>,
    ) = switch(failure) {
        val cluster = useCases.observeBrowseContext().first()?.cluster?.id
        if (cluster == null) Outcome.Failure(KubeFailure.Unexpected("no cluster")) else block(cluster)
    }

    /**
     * Runs a switch, closes the picker and shows the list of the resulting context. Navigating here as well as in the
     * observer covers picking the value that is already set: from Home, that still has to open the list.
     */
    private fun switch(failure: ShellNotice = ShellNotice.SWITCH_FAILED, block: suspend () -> Outcome<*>) {
        setPicker(null)
        viewModelScope.launch {
            when (block()) {
                is Outcome.Success -> {
                    notice.value = null
                    useCases.observeBrowseContext().first()?.let { navigatorImpl.navigate(listRoute(it)) }
                }
                is Outcome.Failure -> notice.value = failure
            }
        }
    }

    private fun closeOverlays() {
        setPicker(null)
        setPalette(null)
    }

    private fun setPicker(slot: ContextSlot?) {
        openPicker.value = slot
        savedState[KEY_PICKER] = slot?.name
    }

    private fun setPalette(request: PaletteRequest?) {
        palette.value = request
        savedState[KEY_PALETTE] = request?.id
        savedState[KEY_PREFILL] = request?.prefill
        if (request != null) savedState[KEY_LAST_PALETTE] = request.id
    }

    private class Chrome(val bar: ContextBarState, val rail: RailState, val clusters: List<ClusterRow>, val stack: DrillStack)

    private fun chromeOf(
        context: BrowseContext?,
        clusters: List<ClusterConfig>,
        windows: Map<ClusterId, Duration>,
        catalog: KindCatalog?,
        kindHistory: PickerHistory,
        stack: DrillStack,
        activity: Int,
    ): Chrome {
        val active = context?.cluster?.id
        val kind = context?.kind?.let { ShellBadges.kind(it, catalog) }
        val bar = ContextBarState(
            cluster = context?.let { ShellBadges.cluster(it.cluster, windows[it.cluster.id]) },
            namespace = context?.let { scopeShown(it, catalog) },
            kind = kind,
            crumbs = crumbsOf(stack),
            activityCount = activity,
            hasPrevious = buildSet {
                if (context?.previousCluster != null) add(ContextSlot.CLUSTER)
                if (context?.previousNamespace != null) add(ContextSlot.NAMESPACE)
                if (context?.previousKind != null) add(ContextSlot.KIND)
            },
        )
        val badges = clusters.map { ShellBadges.cluster(it, windows[it.id]) }
        val rail = RailState(badges, railKinds(catalog, kindHistory, kind))
        val rows = clusters.zip(badges) { config, badge ->
            ClusterRow(badge, config.endpoint.origin.toString(), active = config.id == active)
        }
        return Chrome(bar, rail, rows, stack)
    }

    /** A cluster-scoped kind shows a dash in the namespace chip; the chosen namespace stays for the next kind. */
    private fun scopeShown(context: BrowseContext, catalog: KindCatalog?): NamespaceScope {
        val type = catalog?.find(context.kind) ?: return context.namespace
        return NamespaceScope.effective(type, context.namespace)
    }

    /** Pinned kinds first, then recent ones, at most eight, the current kind always among them. */
    private fun railKinds(catalog: KindCatalog?, history: PickerHistory, current: KindBadge?): List<KindBadge> {
        if (catalog == null) return listOfNotNull(current)
        val byName = catalog.preferred.associateBy { it.groupKind.toString() }
        val picked = (history.favourites + history.recents).distinct().mapNotNull(byName::get).map(ShellBadges::kind)
        val defaults = DEFAULT_RAIL_KINDS.mapNotNull(catalog::find).map(ShellBadges::kind)
        return (listOfNotNull(current) + picked + defaults).distinctBy { it.kind }.take(MAX_RAIL_KINDS)
    }

    /** Breadcrumb segments above the list root: `deploy/api`, `pod/api-7d9f8-x2k4q`. No `else`: a new route names its own. */
    private fun crumbsOf(stack: DrillStack): List<Crumb> = stack.above.map { route ->
        when (route) {
            is Route.Detail -> Crumb("${ShellBadges.kind(route.ref.kind, null).shortName}/${route.ref.name}")
            is Route.ResourceList -> Crumb(ShellBadges.kind(route.kind, null).plural)
            is Route.Logs -> Crumb("logs")
            is Route.Terminal -> Crumb("shell")
            is Route.PortForward -> Crumb("port-forward")
            is Route.Edit -> Crumb("edit")
            is Route.Apply -> Crumb("apply")
            is Route.Access -> Crumb("access")
            is Route.HelmReleases -> Crumb("helm")
            is Route.HelmRelease -> Crumb("helm/${route.release}")
            is Route.ClusterSettings -> Crumb("settings")
            is Route.ServerTrust -> Crumb("server trust")
            is Route.ClusterLogin -> Crumb("login")
            is Route.ConfirmIdentity -> Crumb("confirm")
            is Route.ClusterCredential -> Crumb("credential")
            Route.Home -> Crumb("home")
            Route.Clusters -> Crumb("clusters")
            Route.ImportCluster -> Crumb("add cluster")
            Route.Settings -> Crumb("settings")
            Route.Licences -> Crumb("licences")
            is Route.LicenceText -> Crumb(route.entry)
            Route.Descriptors -> Crumb("descriptors")
            Route.Lock -> Crumb("lock")
            Route.Activity -> Crumb("activity")
        }
    }

    private fun listRoute(context: BrowseContext): Route.ResourceList = Route.ResourceList(
        context.cluster.id,
        context.kind,
        context.namespace,
    )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MAX_RAIL_KINDS = 8
        const val KEY_PICKER = "shell.picker"
        const val KEY_PALETTE = "shell.palette"
        const val KEY_PREFILL = "shell.palette.prefill"
        const val KEY_LAST_PALETTE = "shell.palette.last"

        /** The palette verb the `l` key stands for; the palette explains it when there is nothing to show. */
        const val LOGS_VERB = "logs"
        val DEFAULT_RAIL_KINDS = listOf(GroupKind.POD, GroupKind.DEPLOYMENT, GroupKind.SERVICE, GroupKind.NODE)
    }
}
