package io.github.johnnycube.pock8s.feature.events

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventGrouping
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsQuery
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.navigation.FailurePrompt
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.list.lazyKeys
import io.github.johnnycube.pock8s.ui.time.ageTicker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

data class EventsArgs(val cluster: ClusterId, val scope: NamespaceScope, val clusterLabel: String? = null) {
    companion object {
        fun of(
            route: Route.Events,
            clusterLabel: String? = null,
        ): EventsArgs = EventsArgs(route.cluster, route.scope, clusterLabel)
    }
}

/**
 * The event stream of one cluster and namespace: grouped by involved object and reason with counts and last-seen age,
 * or one line per event; optionally warnings only.
 *
 * The warning filter is applied here, not in the watch: toggling it must not reopen the watch (and flash a syncing
 * state), and the chip shows the warning count either way. Both toggles live in [savedState], so they survive process
 * death as well as rotation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EventsViewModel(
    private val args: EventsArgs,
    observeEvents: ObserveEvents,
    private val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    private val navigator: Navigator,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    clock: Clock = Clock.System,
    ages: Flow<Instant> = ageTicker(clock),
    computation: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** The cluster's short code, followed as the cluster list loads and changes; null while it is not known. */
    clusterCode: Flow<String?> = flowOf(args.clusterLabel),
) : ViewModel(scope) {
    private val retries = MutableStateFlow(0)
    private val prompt = FailurePrompt(navigator)
    private val warningsOnly = MutableStateFlow(savedState.get<Boolean>(WARNINGS_KEY) ?: false)
    private val grouped = MutableStateFlow(savedState.get<Boolean>(GROUPED_KEY) ?: true)

    private val stream: Flow<EventsState> = retries.flatMapLatest { observeEvents(args.cluster, EventsQuery(args.scope)) }

    /** A failure only the user can resolve opens the login or the server trust once ([FailurePrompt]). */
    private val core: Flow<EventsScreenState> = combine(stream, warningsOnly, grouped) { state, warnings, grouped ->
        build(state, warnings, grouped)
    }.flowOn(computation).onEach { core ->
        when (val phase = core.phase) {
            is EventsPhase.Failed -> prompt.failed(args.cluster, phase.failure)
            EventsPhase.Ready -> prompt.recovered()
            else -> Unit
        }
    }

    val state: StateFlow<EventsScreenState> = combine(core, ages, clusterCode) { core, now, code -> core.copy(now = now, cluster = code) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            EventsScreenState(args.cluster, args.clusterLabel, args.scope, grouped = grouped.value, warningsOnly = warningsOnly.value),
        )

    fun onIntent(intent: EventsIntent) {
        when (intent) {
            EventsIntent.ToggleWarnings -> {
                warningsOnly.update { !it }
                savedState[WARNINGS_KEY] = warningsOnly.value
            }
            EventsIntent.ToggleGrouped -> {
                grouped.update { !it }
                savedState[GROUPED_KEY] = grouped.value
            }
            is EventsIntent.OpenInvolved -> navigator.drill(Route.from(NavTarget.Detail(args.cluster, intent.ref, DetailTab.EVENTS)))
            EventsIntent.Retry -> retries.update { it + 1 }
            EventsIntent.Resolve -> (state.value.phase as? EventsPhase.Failed)?.let { resolve(it.failure) }
        }
    }

    /**
     * The cluster of this stream. A namespace switch replaces the route and this ViewModel; the new stream keeps the old
     * rows on screen, dimmed, only for the same cluster (`EventsRoute`).
     */
    internal val handoffKey: Any get() = args.cluster

    /** The login or server trust screen, or local network access in place; the screen reconnects by itself after it. */
    private fun resolve(failure: KubeFailure) {
        if (failure.resolution == FailureResolution.LOCAL_NETWORK) {
            viewModelScope.launch { requestLocalNetworkAccess(args.cluster) }
        } else {
            Route.resolving(args.cluster, failure)?.let(navigator::drill)
        }
    }

    private fun build(state: EventsState, warningsOnly: Boolean, grouped: Boolean): EventsScreenState {
        val (phase, events) = when (state) {
            EventsState.Syncing -> EventsPhase.Syncing to emptyList()
            is EventsState.Ready -> EventsPhase.Ready to state.events
            is EventsState.Forbidden -> EventsPhase.Forbidden(state.failure) to emptyList()
            is EventsState.Unreachable -> EventsPhase.Unreachable(state.since, state.cause, state.reconnecting) to state.stale
            is EventsState.Failed -> EventsPhase.Failed(state.failure) to emptyList()
        }
        val shown = if (warningsOnly) events.filter { it.type == EventType.WARNING } else events
        return EventsScreenState(
            clusterId = args.cluster,
            cluster = args.clusterLabel,
            scope = args.scope,
            phase = phase,
            rows = if (grouped) groups(shown) else singles(shown),
            grouped = grouped,
            warningsOnly = warningsOnly,
            total = events.size,
            warnings = events.count { it.type == EventType.WARNING },
        )
    }

    private fun groups(events: List<KubeEvent>): List<EventRow> = EventGrouping.group(events).map { group ->
        EventRow(
            key = with(group.involved) { rowKey(kind.group, kind.kind, namespace, name, group.reason, group.type.name) },
            involved = group.involved,
            type = group.type,
            reason = group.reason,
            count = group.count,
            lastSeen = group.lastSeen,
            message = group.latestMessage,
        )
    }

    /** The Event's uid, or its name without one, is unique only as long as the server keeps to it. */
    private fun singles(events: List<KubeEvent>): List<EventRow> =
        lazyKeys("event", events.map { it.key }).zip(events, ::single)

    private fun single(key: String, event: KubeEvent): EventRow = EventRow(
        key = key,
        involved = event.involved,
        type = event.type,
        reason = event.reason,
        count = event.count,
        lastSeen = event.lastSeen ?: event.firstSeen,
        message = event.message,
        source = event.source,
    )

    /**
     * One key per group, whatever the cluster wrote into its Events: each part stands behind its length, so no part can end
     * and the next begin elsewhere. Two rows with one key would crash the list.
     */
    private fun rowKey(vararg parts: String?): String = parts.joinToString("") { if (it == null) "-" else "${it.length}:$it" }

    private companion object {
        const val WARNINGS_KEY = "events.warningsOnly"
        const val GROUPED_KEY = "events.grouped"
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
