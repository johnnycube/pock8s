package io.github.johnnycube.pock8s.feature.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.action.OfferedActions
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.drill.DrillRules
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventGrouping
import io.github.johnnycube.pock8s.domain.model.EventsQuery
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.RelationState
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.UsageCapacity
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.usecase.browse.DrillResolution
import io.github.johnnycube.pock8s.domain.usecase.browse.NamespaceTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolveDrill
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescribedObject
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedObject
import io.github.johnnycube.pock8s.domain.usecase.metrics.UsageCapacities
import io.github.johnnycube.pock8s.domain.usecase.resource.DescribeField
import io.github.johnnycube.pock8s.domain.usecase.resource.GetObjectYaml
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSecretReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSecretValue
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealModel
import io.github.johnnycube.pock8s.feature.detail.reveal.SecretRevealSession
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDocument
import io.github.johnnycube.pock8s.navigation.ClusterSettingsSection
import io.github.johnnycube.pock8s.navigation.FailurePrompt
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ActionFlow
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.ActionSteps
import io.github.johnnycube.pock8s.ui.action.PackActionFlow
import io.github.johnnycube.pock8s.ui.action.PackActionState
import io.github.johnnycube.pock8s.ui.action.PackActionSteps
import io.github.johnnycube.pock8s.ui.action.PackEvent
import io.github.johnnycube.pock8s.ui.metrics.PrometheusFeed
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import io.github.johnnycube.pock8s.ui.time.ageTicker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What a detail route carries, plus the cluster's short code for the header. */
data class DetailArgs(
    val cluster: ClusterId,
    val ref: ObjectRef,
    val tab: DetailTab = DetailTab.OVERVIEW,
    val clusterLabel: String? = null,
) {
    companion object {
        fun of(route: Route.Detail, clusterLabel: String? = null): DetailArgs =
            DetailArgs(route.cluster, route.ref, route.tab, clusterLabel)
    }
}

/** Answers one permission question for the detail's cluster; `DetailUseCases` binds it to `CheckAccess`. */
fun interface DetailAccess {
    suspend fun check(namespace: String?, query: AccessQuery): AccessAnswer

    companion object {
        val Unknown: DetailAccess = DetailAccess { _, _ -> AccessAnswer.Unknown }
    }
}

/**
 * The detail of one object: overview with conditions, owner chain and the generic field tree, containers for Pods, the
 * object's events and its YAML.
 *
 * Events and YAML load the first time their tab opens, so a detail pane that follows the list selection on a tablet
 * does not open a watch and fetch a YAML for every row the user passes. The YAML is highlighted and folded on
 * [computation], and read again while its tab is open and the watch says that the object changed ([keepYamlCurrent]).
 * The selected tab lives in [savedState], so it survives process death as well as rotation.
 *
 * A field's description is read from the cluster's schema when the user asks for it and not before: opening a detail
 * downloads no schema. The open description is saved as its path and asked again after process death.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModel(
    private val args: DetailArgs,
    observeObject: ObserveObject,
    observeEvents: ObserveEvents,
    private val getObjectYaml: GetObjectYaml,
    private val observeKinds: ObserveKinds,
    private val resolveDrill: ResolveDrill,
    private val switchNamespace: SwitchNamespace,
    private val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    private val describeField: DescribeField,
    private val navigator: Navigator,
    actionSteps: ActionSteps,
    private val access: DetailAccess = DetailAccess.Unknown,
    /** Says something whenever the cluster's permission cache was invalidated (`ObserveAccessChanges`). */
    private val accessChanges: Flow<Long> = emptyFlow(),
    private val savedState: SavedStateHandle = SavedStateHandle(),
    clock: Clock = Clock.System,
    ages: Flow<Instant> = ageTicker(clock),
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** The reveal of a Secret's values; null where the app wires none, and then no value is ever shown. */
    requestSecretReveal: RequestSecretReveal? = null,
    revealSecretValue: RevealSecretValue? = null,
    /** The reveal's countdown: once a second in the app. */
    revealTicks: Flow<Unit> = SecretRevealSession.everySecond(),
    /** The kind's descriptor; null shows the generic overview only. */
    observeDescribedObject: ObserveDescribedObject? = null,
    /** A built-in pack's actions; null where none is wired, and then none is offered. */
    packSteps: PackActionSteps? = null,
    /** Usage from metrics-server; null where none is wired, and then the overview has no usage section. */
    usageFeed: UsageFeed? = null,
    /** The Prometheus charts; null where none is wired, and then the overview has no Prometheus section. */
    private val prometheusFeed: PrometheusFeed? = null,
    /** The cluster's short code, followed as the cluster list loads and changes; null while it is not known. */
    clusterCode: Flow<String?> = flowOf(args.clusterLabel),
) : ViewModel(scope) {
    private val ref = args.ref
    private val tab = MutableStateFlow(
        savedState.get<String>(TAB_KEY)?.let { saved -> DetailTab.entries.firstOrNull { it.name == saved } } ?: args.tab,
    )
    private val retries = MutableStateFlow(0)
    private val prompt = FailurePrompt(navigator)
    private val eventsWanted = MutableStateFlow(false)
    private val yaml = MutableStateFlow<YamlTabState>(YamlTabState.NotLoaded)

    /**
     * The object's versions the YAML on the tab stands for: its own, and the one the detail had when it was asked for,
     * which it is at least as new as. Null while no YAML is shown.
     */
    private val yamlVersions = MutableStateFlow<Set<String>?>(null)
    private val actions = MutableStateFlow(
        DetailActions(drill = drillWordOf(null), logs = logsAction(), shell = shellAction(), forwarding = portForwardAction()),
    )
    private val message = MutableStateFlow<DetailMessage?>(null)
    private val latest = MutableStateFlow<ObjectDetail?>(null)
    private val field = MutableStateFlow<FieldSheet?>(null)
    private var type: ResourceType? = null

    /**
     * The reveal of this Secret's values: in memory only, never in [savedState]. It ends at Hide, on another tab, when
     * the screen is left ([revealedAt]) or the ViewModel is cleared, and by itself at the lock, the background and
     * after two minutes.
     */
    private val reveal: SecretRevealSession? = if (ref.kind == GroupKind.SECRET && requestSecretReveal != null &&
        revealSecretValue != null
    ) {
        SecretRevealSession(
            args.cluster,
            ref,
            request = { cluster, secret, uid -> requestSecretReveal(cluster, secret, uid) },
            reveal = { grant, path -> revealSecretValue(grant, path) },
            scope = viewModelScope,
            ticks = revealTicks,
        )
    } else {
        null
    }

    /** What the navigator showed on top when a value was asked for: once another route is on top, the screen was left. */
    private var revealedAt: Route? = null
    private var yamlJob: Job? = null
    private var fieldJob: Job? = null

    /**
     * The standard actions on this object. Check after an unknown outcome shows its overview, read again; after a run
     * now it opens the Job that may have been created.
     */
    private val actionFlow = ActionFlow(args.cluster, actionSteps, viewModelScope, onCheck = { checked ->
        if (checked == ref) {
            tab.value = DetailTab.OVERVIEW
            retries.update { it + 1 }
        } else {
            navigator.drill(Route.from(NavTarget.Detail(args.cluster, checked)))
        }
    })

    /** A built-in pack's action on this object: prepare, dry run, confirmation, send, all through the domain's use cases. */
    private val packFlow: PackActionFlow? = packSteps?.let { PackActionFlow(args.cluster, ref, it, viewModelScope) }

    /** What `packOffer` said last, for the check of a start. */
    private val packOffered = MutableStateFlow(PackActionsModel())

    /**
     * The locked action the user tapped for its hint. Its reason is read again from what the detail offers now, so
     * the hint goes when the action becomes allowed or is no longer offered ([hintOf]).
     */
    private val hinted = MutableStateFlow<HintedAction?>(null)

    /** Where the kind's descriptor says a drill leads, while it is applied; null for the generic rules. */
    private val descriptorDrill = MutableStateFlow<DrillTarget?>(null)

    /** The writes for the object as it is now: cordon or uncordon, not both, once it was read. */
    private val shownActions: Flow<DetailActions> = combine(actions, latest, descriptorDrill) { actions, detail, drillTarget ->
        val known = type ?: return@combine actions
        val offered = OfferedActions.of(known, ref.name, detail).map { it.action }.toSet()
        actions.copy(drill = drillWordOf(known, drillTarget), writes = actions.writes.filter { it.action == null || it.action in offered })
    }

    /** One watch for the core state and the owner chain. */
    private val objectStates: Flow<ObjectState> = retries.flatMapLatest { observeObject(args.cluster, ref) }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    /** A failure only the user can resolve opens the login or the server trust once ([FailurePrompt]). */
    private val core: Flow<Core> = objectStates.map { build(it) }.flowOn(computation).onEach { core ->
        when (val phase = core.phase) {
            is DetailPhase.Failed -> prompt.failed(args.cluster, phase.failure)
            DetailPhase.Ready -> prompt.recovered()
            else -> Unit
        }
    }

    /**
     * Walks up controller owners (`pod › rs › deploy`) so the breadcrumb shows the whole chain. Each step waits a few
     * seconds at most; a missing or forbidden owner ends the chain where it is, never the screen.
     */
    private val owners: Flow<List<ObjectRef>> = objectStates
        .map { state -> detailOf(state)?.let(::controllerOwner) }
        .distinctUntilChanged()
        .flatMapLatest { direct ->
            if (direct == null) {
                flowOf(emptyList())
            } else {
                flow {
                    val chain = ArrayDeque(listOf(direct))
                    emit(chain.toList())
                    repeat(MAX_OWNER_DEPTH) {
                        val parent = withTimeoutOrNull(OWNER_TIMEOUT) {
                            observeObject(args.cluster, chain.first()).firstOrNull { it !is ObjectState.Loading }
                        }
                        val next = (parent as? ObjectState.Ready)?.detail?.let(::controllerOwner) ?: return@flow
                        if (next in chain) return@flow
                        chain.addFirst(next)
                        emit(chain.toList())
                    }
                }
            }
        }

    private val events: Flow<EventsTabState> = eventsWanted.flatMapLatest { wanted ->
        if (!wanted) {
            flowOf(EventsTabState.Loading)
        } else {
            val scope = ref.namespace?.let { NamespaceScope.Named(it) } ?: NamespaceScope.All
            observeEvents(args.cluster, EventsQuery(scope, involved = ref)).map(::eventsTab)
        }
    }

    /**
     * The kind's descriptor applied to the object as it changes, read on [computation]; its relations are looked up when
     * their targets change. The object is masked again first, as everything this screen shows.
     */
    private val described: Flow<DescribedObject> = (
        observeDescribedObject?.let { observe ->
            observe(args.cluster, ref.kind, objectStates.map { state -> detailOf(state)?.let(SecretMasking::mask) }.distinctUntilChanged())
                .flowOn(computation)
        } ?: flowOf(DescribedObject())
        ).onEach { descriptorDrill.value = (it.comfort as? KindComfort.Applied)?.entry?.drill }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    /**
     * The pack's actions on this object: each one's permission asked in the call's namespace, again whenever the
     * cluster's permission cache was invalidated. Only an allowed one runs. A denied one, and one the review cannot
     * answer, is offered locked with its permission: a tap says why and starts nothing, and an unknown one is never
     * run on the chance, since a pack's action is an extra.
     */
    private val packOffer: Flow<PackActionsModel> = if (packFlow == null) {
        flowOf(PackActionsModel())
    } else {
        combine(
            described.map { it.pack to it.actions }.distinctUntilChanged(),
            accessChanges.onStart { emit(BEFORE_ANY_CHANGE) },
        ) { offered, _ -> offered }.mapLatest { (pack, actions) ->
            if (pack == null || actions.isEmpty()) {
                PackActionsModel()
            } else {
                PackActionsModel(
                    pack,
                    actions.map { action ->
                        val permission = action.permission
                        val blocked = when (val answer = access.check(permission.namespace, permission.query)) {
                            AccessAnswer.Allowed -> null
                            is AccessAnswer.Denied -> ActionBlock(answer.missing)
                            AccessAnswer.Unknown -> ActionBlock(MissingPermission(permission.query, permission.namespace), checked = false)
                        }
                        PackActionModel(action.id, action.label, blocked)
                    },
                )
            }
        }.distinctUntilChanged()
    }.onEach { packOffered.value = it }

    /**
     * The usage of a node, a pod or a workload's pods, read only while the overview is on screen: the state stops five
     * seconds after the screen is no longer collected, and another tab ends the reads at once. What the object may use
     * comes from the object as it is now.
     */
    private val usage: Flow<UsageModel?> = if (usageFeed == null) {
        flowOf(null)
    } else {
        combine(tab, objectStates.map { state -> detailOf(state)?.let(UsageCapacities::targetOf) }.distinctUntilChanged()) { tab, target ->
            target.takeIf { tab == DetailTab.OVERVIEW }
        }.distinctUntilChanged().flatMapLatest { target ->
            if (target == null) {
                flowOf(null)
            } else {
                combine(usageFeed(args.cluster, target), latest) { read, detail ->
                    val pods = (read as? UsageState.Ready)?.pods
                    UsageModel(read, detail?.let { UsageCapacities.of(it, pods) } ?: UsageCapacity.Unknown)
                }
            }
        }
    }

    /**
     * The Prometheus charts of a node, a pod or a workload, read only while the overview is on screen, as the usage.
     * The feed reads nothing while the cluster's opt-in is off. The demo cluster has no Prometheus and no setting for one, so there
     * is no section and no warning that asks to set one up.
     */
    private val prometheus: Flow<PrometheusState?> = if (prometheusFeed == null || args.cluster.isDemo) {
        flowOf(null)
    } else {
        combine(tab, objectStates.map { state -> detailOf(state)?.let(UsageCapacities::targetOf) }.distinctUntilChanged()) { tab, target ->
            target.takeIf { tab == DetailTab.OVERVIEW }
        }.distinctUntilChanged().flatMapLatest { target ->
            if (target == null) flowOf(null) else prometheusFeed.observe(args.cluster, target)
        }
    }

    /** [health] is the generic verdict; the overview's own is that one with the descriptor's rule ([overviewOf]). */
    private class Core(
        val phase: DetailPhase,
        val overview: OverviewModel?,
        val health: HealthVerdict,
        val containers: List<ContainerModel>,
    )

    /** The overview with the owner chain and the health the kind's list shows for the same object. */
    private fun overviewOf(core: Core, owners: List<ObjectRef>, described: DescribedObject): OverviewModel? {
        val health = core.health.judgedBy(described.health)
        return core.overview?.copy(owners = owners, health = health.shown, reason = health.reason)
    }

    private data class Extras(
        val events: EventsTabState,
        val yaml: YamlTabState,
        val actions: DetailActions,
        val message: DetailMessage?,
        val field: FieldSheet?,
    )

    /** The YAML, kept current only while the state is collected: a detail behind the editor or another screen reads nothing. */
    private val currentYaml: Flow<YamlTabState> = merge(yaml, flow { keepYamlCurrent() })

    private val extras: Flow<Extras> = combine(events, currentYaml, shownActions, message, field, ::Extras)

    private val revealState: Flow<RevealModel> = reveal?.state ?: flowOf(RevealModel())

    private class Timed(
        val now: Instant,
        val action: ActionFlowState,
        val pack: PackActionState,
        val packActions: PackActionsModel,
        val hinted: HintedAction?,
    )

    private val timed: Flow<Timed> =
        combine(ages, actionFlow.state, packFlow?.state ?: flowOf(PackActionState()), packOffer, hinted, ::Timed)

    private class Shown(
        val tab: DetailTab,
        val reveal: RevealModel,
        val described: DescribedObject,
        val usage: UsageModel?,
        val prometheus: PrometheusState?,
    )

    val state: StateFlow<DetailState> = combine(
        core,
        owners,
        combine(tab, revealState, described, usage, prometheus, ::Shown),
        extras,
        timed,
    ) {
            core,
            owners,
            shown,
            extras,
            timed,
        ->
        val tab = shown.tab
        // The last known state of an object that is gone: nothing that asks the cluster for the object is offered on it.
        val gone = core.phase == DetailPhase.Deleted
        val actions = if (gone) extras.actions.ofADeletedObject() else extras.actions
        val packActions = if (gone) PackActionsModel() else timed.packActions
        val hint = timed.hinted?.let { hintOf(it, actions, packActions) }
        // Allowed now or gone: the tap is forgotten, so a later denial does not bring back a card nobody asked for.
        if (hint == null && timed.hinted != null) hinted.compareAndSet(timed.hinted, null)
        DetailState(
            ref = ref,
            clusterId = args.cluster,
            cluster = args.clusterLabel,
            tab = tab,
            phase = core.phase,
            overview = overviewOf(core, owners, shown.described),
            containers = core.containers,
            events = extras.events,
            yaml = extras.yaml,
            actions = actions,
            action = timed.action,
            now = timed.now,
            packActions = packActions,
            packAction = timed.pack,
            hint = hint,
            message = extras.message,
            field = extras.field,
            reveal = shown.reveal,
            described = shown.described,
            usage = shown.usage,
            prometheus = shown.prometheus,
        )
    }.combine(clusterCode) { shown, code ->
        shown.copy(cluster = code)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        DetailState(ref, args.cluster, args.clusterLabel, tab = tab.value),
    )

    init {
        tabOpened(tab.value)
        savedState.get<Array<String>>(FIELD_KEY)?.let { FieldPath.decode(it.toList()) }?.let(::describe)
        // Once at the start, and again whenever a cached permission was forgotten (a 403 somewhere, new credentials,
        // a refresh in My Access): a lock shown here must not outlive what the app knows.
        viewModelScope.launch {
            accessChanges.onStart { emit(BEFORE_ANY_CHANGE) }.collectLatest { loadActions() }
        }
        reveal?.let { session ->
            // A value read after a change the page does not show yet says so; a newer version of the Secret drops every
            // value read before it; another uid under the name ends the reveal.
            viewModelScope.launch {
                latest.collect { detail ->
                    val masked = detail?.let { SecretMasking.mask(it).content }
                    session.objectChanged(detail?.uid, detail?.resourceVersion) { value ->
                        val mask = masked?.let { maskAt(it, value.path) }
                        mask == null || value.differsFrom(mask)
                    }
                }
            }
            // Another route on top: the screen was left, as by Back or a drill; rotation keeps the stack and the reveal.
            viewModelScope.launch {
                navigator.stack.collect { stack ->
                    val at = revealedAt ?: return@collect
                    if (stack.top != at) endReveal()
                }
            }
        }
    }

    override fun onCleared() {
        endReveal()
    }

    private fun endReveal() {
        revealedAt = null
        reveal?.end()
    }

    /** The page shows the last known state of an object that is gone; a late tap then opens and starts nothing either. */
    private val deleted: Boolean get() = state.value.phase == DetailPhase.Deleted

    fun onIntent(intent: DetailIntent) {
        when (intent) {
            is DetailIntent.SelectTab -> {
                if (intent.tab != tab.value) endReveal()
                closeField()
                tab.value = intent.tab
                savedState[TAB_KEY] = intent.tab.name
                tabOpened(intent.tab)
            }
            is DetailIntent.OpenOwner -> navigator.drill(Route.from(NavTarget.Detail(args.cluster, intent.ref)))
            DetailIntent.Drill -> drill()
            is DetailIntent.OpenRelation -> if (relationFound(intent.ref)) {
                navigator.drill(Route.from(NavTarget.Detail(args.cluster, intent.ref)))
            }
            is DetailIntent.OpenLogs -> if (!deleted) {
                LogTarget.of(ref, intent.container)?.let { navigator.drill(Route.Logs(args.cluster, it)) }
            }
            is DetailIntent.OpenShell -> openShell(intent.container)
            DetailIntent.OpenPortForward -> if (!deleted && actions.value.forwarding?.enabled == true) {
                navigator.drill(Route.PortForward(args.cluster, ref))
            }
            DetailIntent.Copied -> message.value = DetailMessage.Copied
            DetailIntent.CopiedSensitive -> message.value = DetailMessage.CopiedSensitive
            DetailIntent.ReloadYaml -> loadYaml()
            DetailIntent.Retry -> retries.update { it + 1 }
            DetailIntent.Resolve -> (state.value.phase as? DetailPhase.Failed)?.let { resolve(it.failure) }
            DetailIntent.DismissMessage -> message.value = null
            is DetailIntent.DescribeField -> describe(intent.path)
            DetailIntent.RetryField -> field.value?.let { describe(it.path) }
            DetailIntent.CloseField -> closeField()
            // Only what the detail shows enabled: not while the access review is pending, not what it denies.
            is DetailIntent.Act -> if (state.value.actions.writes.any { it.action == intent.action && it.enabled }) {
                actionFlow.start(ref, intent.action)
            }
            is DetailIntent.Action -> actionFlow.onEvent(intent.event)
            is DetailIntent.OnScreen -> {
                actionFlow.onScreen(intent.shown)
                packFlow?.onScreen(intent.shown)
            }
            // A start only for what the detail offers now: allowed by the cluster, its `when` holding on the object.
            is DetailIntent.Pack -> when (val event = intent.event) {
                is PackEvent.Start -> if (!deleted && packOffered.value.isOffered(event)) {
                    hinted.value = null
                    packFlow?.onEvent(event)
                }
                else -> packFlow?.onEvent(event)
            }
            is DetailIntent.Explain -> if (hintOf(intent.action, state.value.actions, packOffered.value) != null) {
                hinted.value = intent.action
            }
            DetailIntent.DismissHint -> hinted.value = null
            DetailIntent.Edit -> if (!deleted) navigator.drill(Route.Edit(args.cluster, ref))
            is DetailIntent.ShowValue -> showValue(intent.path)
            DetailIntent.HideValues -> endReveal()
            is DetailIntent.ToggleBase64 -> reveal?.toggleBase64(intent.path)
            DetailIntent.ValueCopied -> message.value = DetailMessage.CopiedValue
            DetailIntent.ValueNotCopied -> message.value = DetailMessage.ValueNotCopied
            DetailIntent.CopyCleared -> message.update {
                if (it == DetailMessage.CopiedValue ||
                    it == DetailMessage.CopiedSensitive
                ) {
                    null
                } else {
                    it
                }
            }
            is DetailIntent.DismissPrometheusWarning -> dismissPrometheusWarning(intent.warning)
            DetailIntent.OpenPrometheusSettings ->
                navigator.drill(Route.ClusterSettings(args.cluster, ClusterSettingsSection.METRICS))
            is DetailIntent.FilterByLabel -> {
                val scope = ref.namespace?.let { NamespaceScope.Named(it) } ?: NamespaceScope.ClusterWide
                // A filter on the list, not the list itself: Back drops it first and stays on the list. The server checked
                // the label when it stored it; one that fails the label syntax anyway is not sent back to it.
                LabelSelector.equal(intent.key, intent.value)?.let { selector ->
                    navigator.drill(Route.ResourceList(args.cluster, ref.kind, scope, labelFilter = selector))
                }
            }
        }
    }

    /**
     * One value of the Secret, on the Overview, for the uid the page shows: the prompt names exactly that object, and a
     * Secret made again under the name is another reveal.
     */
    private fun showValue(path: ObjectPath) {
        val session = reveal ?: return
        if (tab.value != DetailTab.OVERVIEW) return
        val uid = latest.value?.uid?.takeIf { it.isNotEmpty() } ?: return
        if (revealedAt == null) revealedAt = navigator.stack.value.top
        session.show(path, uid)
    }

    /** Only the path is saved: the schema is the cluster's, and is asked again when the screen comes back. */
    private fun describe(path: FieldPath) {
        fieldJob?.cancel()
        savedState[FIELD_KEY] = path.encode().toTypedArray()
        field.value = FieldSheet(path, FieldContent.Loading)
        fieldJob = viewModelScope.launch {
            val content = when (val outcome = describeField(args.cluster, ref.kind, path)) {
                is Outcome.Failure -> FieldContent.Failed(outcome.failure)
                is Outcome.Success -> FieldContent.Answered(outcome.value)
            }
            field.value = FieldSheet(path, content)
        }
    }

    private fun closeField() {
        fieldJob?.cancel()
        savedState.remove<Array<String>>(FIELD_KEY)
        field.value = null
    }

    /** The login or server trust screen, or local network access in place; the screen reconnects by itself after it. */
    private fun resolve(failure: KubeFailure) {
        if (failure.resolution == FailureResolution.LOCAL_NETWORK) {
            viewModelScope.launch { requestLocalNetworkAccess(args.cluster) }
        } else {
            Route.resolving(args.cluster, failure)?.let(navigator::drill)
        }
    }

    private fun tabOpened(tab: DetailTab) {
        when (tab) {
            DetailTab.EVENTS -> eventsWanted.value = true
            DetailTab.YAML -> if (yaml.value is YamlTabState.NotLoaded) loadYaml()
            DetailTab.OVERVIEW, DetailTab.CONTAINERS -> Unit
        }
    }

    private fun loadYaml() {
        yamlJob?.cancel()
        yamlVersions.value = null
        yaml.value = YamlTabState.Loading
        yamlJob = viewModelScope.launch {
            val known = latest.value?.resourceVersion
            when (val outcome = getObjectYaml(args.cluster, ref)) {
                is Outcome.Failure -> yaml.value = YamlTabState.Failed(outcome.failure)
                is Outcome.Success -> showYaml(outcome.value, known)
            }
        }
    }

    private suspend fun showYaml(text: String, known: String?) {
        val document = withContext(computation) { YamlDocument.parse(text) }
        yaml.value = YamlTabState.Ready(document, text)
        yamlVersions.value = setOfNotNull(document.resourceVersion, known)
    }

    /**
     * Reads the YAML again when the watch has a version of the object that the shown text does not stand for: after a
     * save, an action or anyone else's change. Only while the YAML tab is open and the object is there; a change behind
     * another tab is read when the tab opens. The first change is read at once, further ones at most every
     * [YAML_REFRESH_INTERVAL], and the last one always.
     */
    private suspend fun keepYamlCurrent(): Nothing {
        val watched = objectStates.map { (it as? ObjectState.Ready)?.detail?.resourceVersion }.distinctUntilChanged()
        val due = combine(tab, yamlVersions, watched) { tab, shown, version ->
            version?.takeIf { tab == DetailTab.YAML && shown != null && it !in shown }
        }
        while (true) {
            refreshYaml(due.filterNotNull().first())
            delay(YAML_REFRESH_INTERVAL)
        }
    }

    /** The text on the tab stays until the new one is there, so the reader keeps the place. */
    private suspend fun refreshYaml(version: String) {
        when (val outcome = getObjectYaml(args.cluster, ref)) {
            is Outcome.Success -> showYaml(outcome.value, version)
            is Outcome.Failure -> {
                val failure = outcome.failure
                when {
                    // Deleted since: the watch says so, over the last text.
                    failure is KubeFailure.NotFound -> yamlVersions.update { it?.plus(version) }
                    // The detail tells a lost connection itself; the next round tries again.
                    failure.passes() -> Unit
                    // Nothing a repeat would change: said with its Retry, rather than an old text shown as the object's.
                    else -> {
                        yamlVersions.value = null
                        yaml.value = YamlTabState.Failed(failure)
                    }
                }
            }
        }
    }

    private fun build(state: ObjectState): Core {
        val phase = when (state) {
            ObjectState.Loading -> DetailPhase.Loading
            is ObjectState.Ready -> DetailPhase.Ready
            is ObjectState.Deleted -> DetailPhase.Deleted
            is ObjectState.Forbidden -> DetailPhase.Forbidden(state.failure)
            is ObjectState.Unreachable -> DetailPhase.Unreachable(state.since, state.cause, state.reconnecting)
            is ObjectState.Failed -> DetailPhase.Failed(state.failure)
        }
        val detail = detailOf(state)
        if (detail != null) latest.value = detail
        // The domain masks every ObjectDetail; masking again is cheap insurance for a screen that shows Secrets.
        val shown = detail?.let(SecretMasking::mask)
        return Core(
            phase = phase,
            overview = shown?.let(::overview),
            health = shown?.health ?: HealthVerdict.None,
            containers = if (ref.kind == GroupKind.POD && shown != null) Containers.of(shown.content) else emptyList(),
        )
    }

    private fun detailOf(state: ObjectState): ObjectDetail? = when (state) {
        is ObjectState.Ready -> state.detail
        is ObjectState.Deleted -> state.lastKnown
        is ObjectState.Unreachable -> state.stale
        ObjectState.Loading, is ObjectState.Forbidden, is ObjectState.Failed -> null
    }

    private fun overview(detail: ObjectDetail): OverviewModel = OverviewModel(
        health = detail.health.shown,
        reason = detail.health.reason,
        uid = detail.uid,
        resourceVersion = detail.resourceVersion,
        generation = detail.generation,
        createdAt = detail.createdAt,
        deletionRequestedAt = detail.deletionRequestedAt,
        labels = detail.labels.toList().sortedBy { it.first },
        annotations = detail.annotations.toList().sortedBy { it.first },
        revealableAnnotations = FieldTree.lines(detail.content.at(*ANNOTATIONS), detail.ref.kind, ANNOTATIONS.asList())
            .filter { (it.value as? TreeValue.Hidden)?.reveal != null }.associateBy { it.key },
        owners = listOfNotNull(controllerOwner(detail)),
        conditions = detail.conditions.map(::condition),
        finalizers = detail.finalizers,
        spec = FieldTree.lines(detail.spec),
        status = FieldTree.lines(detail.status),
        other = FieldTree.lines(
            FieldNode.Fields(
                detail.content.entries.filter { it.name !in setOf("metadata", "spec", "status", "apiVersion", "kind") },
            ),
            revealsFor = detail.ref.kind,
        ),
    )

    private fun controllerOwner(detail: ObjectDetail): ObjectRef? =
        (detail.owners.firstOrNull { it.controller } ?: detail.owners.firstOrNull())?.ref

    private suspend fun loadActions() {
        val kinds = observeKinds(args.cluster, ref.namespace?.let { NamespaceScope.Named(it) } ?: NamespaceScope.ClusterWide)
            .filterIsInstance<KindsState.Ready>()
            .first()
        val found = kinds.catalog.find(ref.kind) ?: return
        type = found
        // The questions name the object: a permission granted by `resourceNames` holds for it alone. Both sides of a
        // toggle are asked; what the object is now picks one (`shownActions`).
        val writes = OfferedActions.of(found, ref.name).map { it.action to it.permission } +
            // Edit YAML saves with an update of the whole object; a kind that discovery lists without `update` is not
            // offered it at all.
            listOfNotNull(if (found.canUpdate) null to ActionPermissions.of(ActionVerb.UPDATE, found, ref.name) else null)
        val logs = logsAction()
        val shell = shellAction()
        val forwarding = portForwardAction()
        // A re-check keeps what is shown until the new answers are in, so nothing flickers.
        if (actions.value == DetailActions()) {
            actions.value =
                DetailActions(
                    drillWordOf(found),
                    logs,
                    ordered(
                        writes.map { (action, _) ->
                            WriteActionModel(action, checked = false)
                        },
                    ),
                    shell,
                )
                    .copy(forwarding = forwarding)
        }
        suspend fun missing(query: AccessQuery) = (access.check(ref.namespace, query) as? AccessAnswer.Denied)?.missing
        // At once, not one after another: on a cluster whose rules review is incomplete each is a review of its own.
        actions.value = coroutineScope {
            val logsAnswer = logs?.let { async { LogsActionModel(missing(ActionPermissions.logs(ref))) } }
            val writeAnswers = writes.map { (action, query) -> async { WriteActionModel(action, missing(query)) } }
            // Both verbs of pods/exec: the server asks for get or create depending on its version.
            val shellAnswers = shell?.let { ActionPermissions.shell(ref).map { query -> async { missing(query) } } }
            // Both verbs of pods/portforward, on the pod itself; a service's pod is checked on the start screen.
            val forwardAnswers = forwarding?.takeIf { ref.kind == GroupKind.POD }?.let {
                ActionPermissions.forwarding(ref).map { query -> async { missing(query) } }
            }
            DetailActions(
                drillWordOf(found),
                logsAnswer?.await(),
                ordered(writeAnswers.awaitAll()),
                shellAnswers?.let { ShellActionModel(it.awaitAll().firstOrNull { missing -> missing != null }) },
                forwarding?.let { PortForwardActionModel(forwardAnswers?.awaitAll()?.firstOrNull { missing -> missing != null }) },
            )
        }
    }

    /**
     * The hint for [action] from what the detail offers ([actions], [packs]): why it is locked; null for one that
     * may run or is not offered, so no hint shows.
     */
    private fun hintOf(action: HintedAction, actions: DetailActions, packs: PackActionsModel): ActionHint? {
        val missing = when (action) {
            is HintedAction.Write -> actions.writes.firstOrNull { it.action == action.action }?.missing
            HintedAction.Logs -> actions.logs?.missing
            HintedAction.Shell -> actions.shell?.missing
            HintedAction.PortForward -> actions.forwarding?.missing
            is HintedAction.Pack -> {
                val block = packs.actions.firstOrNull { it.id == action.id && it.label == action.label }?.blocked
                return block?.let { ActionHint(action, it) }
            }
        }
        return missing?.let { ActionHint(action, ActionBlock(it)) }
    }

    /** The standard actions in the domain's order, with the YAML edit before delete, which comes last. */
    private fun ordered(writes: List<WriteActionModel>): List<WriteActionModel> =
        writes.filter { it.action != StandardAction.DELETE } + writes.filter { it.action == StandardAction.DELETE }

    private fun logsAction(): LogsActionModel? = LogTarget.of(ref)?.let { LogsActionModel() }

    private fun shellAction(): ShellActionModel? = if (ref.kind == GroupKind.POD && ref.namespace != null) ShellActionModel() else null

    private fun portForwardAction(): PortForwardActionModel? =
        if ((ref.kind == GroupKind.POD || ref.kind == GroupKind.SERVICE) && ref.namespace != null) PortForwardActionModel() else null

    /** Only the warning on screen: a stale tap cannot hide one the user has not read. */
    private fun dismissPrometheusWarning(warning: PrometheusWarning) {
        val feed = prometheusFeed ?: return
        val shown = state.value.prometheus as? PrometheusState.Warning ?: return
        if (!shown.dismissible || shown.detection.warning != warning) return
        viewModelScope.launch {
            message.value = when (val outcome = feed.dismiss(args.cluster, warning)) {
                is Outcome.Success -> DetailMessage.PrometheusWarningHidden
                is Outcome.Failure -> DetailMessage.PrometheusWarningNotHidden(outcome.failure)
            }
        }
    }

    /**
     * A pod with one main container opens its shell; with several, the Containers tab shows them to pick one. The
     * terminal asks the guard before anything goes out, so this only navigates.
     */
    private fun openShell(container: String?) {
        if (deleted || actions.value.shell?.enabled != true) return
        val name = container ?: state.value.containers.filter { it.kind == ContainerKind.MAIN }.singleOrNull()?.name
        if (name != null) {
            navigator.drill(Route.Terminal(args.cluster, ref, name))
        } else {
            onIntent(DetailIntent.SelectTab(DetailTab.CONTAINERS))
        }
    }

    /** A target the overview shows as found: a tap on any other row, or a stale intent, opens nothing. */
    private fun relationFound(target: ObjectRef): Boolean = state.value.described.relations.any { relation ->
        relation.targets.any { it.ref == target && it.state == RelationState.Found }
    }

    private fun drillWordOf(type: ResourceType?, descriptorTarget: DrillTarget? = null): DrillWord? {
        val target = DrillRules.resolve(ref.kind.group, ref.kind.kind, descriptorTarget, hasScaleSelector = type?.hasScale ?: false)
        return when (target) {
            DrillTarget.Containers -> DrillWord.CONTAINERS
            DrillTarget.OwnedJobs -> DrillWord.JOBS
            DrillTarget.SetNamespace -> DrillWord.NAMESPACE
            DrillTarget.PodsBySelector, DrillTarget.PodsOnNode -> DrillWord.PODS
            DrillTarget.PodsMountingClaim, DrillTarget.ManagedObjects, DrillTarget.Logs, DrillTarget.None -> null
        }
    }

    private fun drill() {
        val detail = latest.value ?: return
        val type = type ?: return
        val row = ResourceRow(
            key = RowKey.of(detail.uid, ref),
            ref = ref,
            uid = detail.uid,
            cells = emptyList(),
            health = detail.health,
            labels = detail.labels,
            createdAt = detail.createdAt,
            owners = detail.owners,
        )
        viewModelScope.launch {
            when (val resolved = resolveDrill(args.cluster, type, row, descriptorDrill.value)) {
                is Outcome.Failure -> message.value = DetailMessage.DrillFailed(resolved.failure)
                is Outcome.Success -> when (val resolution = resolved.value) {
                    is DrillResolution.Navigate -> {
                        val target = resolution.target
                        // A Pod drills to its own Containers tab: switch the tab instead of stacking the same object.
                        if (target is NavTarget.Detail && target.ref == ref) {
                            onIntent(DetailIntent.SelectTab(target.tab))
                        } else {
                            navigator.drill(Route.from(target))
                        }
                    }
                    is DrillResolution.ChangeContext -> resolution.context.namespace?.let {
                        switchNamespace(args.cluster, NamespaceTarget.To(it))
                    }
                }
            }
        }
    }

    private fun eventsTab(state: EventsState): EventsTabState = when (state) {
        EventsState.Syncing -> EventsTabState.Loading
        is EventsState.Ready -> EventsTabState.Ready(groups(state.events))
        is EventsState.Forbidden -> EventsTabState.Forbidden(state.failure)
        is EventsState.Unreachable -> EventsTabState.Unreachable(groups(state.stale), state.since, state.reconnecting)
        is EventsState.Failed -> EventsTabState.Failed(state.failure)
    }

    private fun groups(events: List<KubeEvent>): List<EventGroupModel> =
        EventGrouping.group(events).map { EventGroupModel(it.reason, it.type, it.count, it.lastSeen, it.latestMessage) }

    private fun condition(view: ConditionView): ConditionModel = ConditionModel(
        view.type,
        view.status,
        view.reason,
        view.message,
        Conditions.health(view),
    )

    private companion object {
        const val TAB_KEY = "detail.tab"
        const val FIELD_KEY = "detail.field"
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** No invalidation count is negative: the first check runs whether or not the session is live yet. */
        const val BEFORE_ANY_CHANGE = -1L
        const val MAX_OWNER_DEPTH = 4
        val OWNER_TIMEOUT = 3.seconds

        /** Between two reads of the YAML of an object that keeps changing, such as a Lease or a rollout's status. */
        val YAML_REFRESH_INTERVAL = 5.seconds
    }
}

private val ANNOTATIONS = arrayOf("metadata", "annotations")

/** The mask at [path] (keys only) of a masked object's [content], or null when nothing masked stands there. */
internal fun maskAt(content: FieldNode.Fields, path: ObjectPath): FieldNode.Masked? {
    var node: FieldNode = content
    path.steps.forEach { step ->
        val key = (step as? ObjectPath.Step.Key)?.name ?: return null
        node = (node as? FieldNode.Fields)?.get(key) ?: return null
    }
    return node as? FieldNode.Masked
}

/**
 * Health of one condition for the glyph beside it. Most conditions say something good when `True` (`Ready`,
 * `Available`); pressure and failure conditions say something bad, so their polarity is reversed.
 */
internal object Conditions {
    private val negative = listOf("Pressure", "Failed", "Failure", "Degraded", "Stalled", "Unavailable", "Error")

    fun health(view: ConditionView): HealthState {
        val inverted = negative.any { view.type.endsWith(it) } || view.type == "NetworkUnavailable"
        return when (view.status) {
            "True" -> if (inverted) HealthState.WARNING else HealthState.HEALTHY
            "False" -> if (inverted) HealthState.HEALTHY else HealthState.WARNING
            else -> HealthState.UNKNOWN
        }
    }
}

/** Whether the same read may work a little later: the connection, the lock, a busy or a broken server, a renewed sign-in. */
private fun KubeFailure.passes(): Boolean = when (this) {
    is KubeFailure.Unreachable, KubeFailure.Timeout, KubeFailure.SessionClosed, KubeFailure.VaultLocked,
    is KubeFailure.TooManyRequests, KubeFailure.SignInRenewed,
    -> true
    is KubeFailure.Server -> code >= SERVER_ERROR
    else -> false
}

private const val SERVER_ERROR = 500
