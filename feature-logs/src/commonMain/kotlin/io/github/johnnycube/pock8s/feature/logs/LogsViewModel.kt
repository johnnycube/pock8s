package io.github.johnnycube.pock8s.feature.logs

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogResume
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogSourceChoice
import io.github.johnnycube.pock8s.domain.model.LogSourceState
import io.github.johnnycube.pock8s.domain.model.LogSourceStatus
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.LogsState
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
import io.github.johnnycube.pock8s.navigation.FailurePrompt
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

data class LogsArgs(
    val cluster: ClusterId,
    val target: LogTarget,
    val options: LogOptions = LogOptions(),
    val clusterLabel: String? = null,
) {
    companion object {
        fun of(route: Route.Logs, clusterLabel: String? = null): LogsArgs =
            LogsArgs(route.cluster, route.target, route.options, clusterLabel)
    }
}

/**
 * The log viewer of a container, a pod or a workload.
 *
 * Streams run only while the screen collects [state]: `collectAsStateWithLifecycle` stops in the background, and after
 * [STOP_TIMEOUT_MILLIS] the follow stops with it, so no log streams behind the user's back and rotation does not
 * reconnect. When the screen comes back, the follow resumes from the buffer it had, with a marker and a fresh tail after
 * each source's last line. Retry resumes the same way.
 *
 * Saved state holds what the user chose: options, filter, the shown and hidden sources, wrap and follow. Never lines:
 * logs may contain secrets, and secrets never reach disk. The buffer lives in this ViewModel's memory only, so after
 * process death the follow starts over with a fresh tail.
 *
 * Hiding a source stops its stream and hides its lines without dropping them, so showing it again brings them back.
 * The timestamp toggle is display only and the text filter runs here, so neither reopens a stream.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LogsViewModel(
    private val args: LogsArgs,
    followLogs: FollowLogs,
    private val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    private val navigator: Navigator,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val limits: LogLimits = LogLimits(),
    computation: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** The cluster's short code, followed as the cluster list loads and changes; null while it is not known. */
    clusterCode: Flow<String?> = flowOf(args.clusterLabel),
) : ViewModel(scope) {
    /** What the user chose and sees, apart from the sources. */
    private data class View(
        val previous: Boolean,
        val timestamps: Boolean,
        val filter: String,
        val wrap: Boolean?,
        val following: Boolean,
        /** Newest buffer position when follow paused; later lines count as new. Memory only: positions restart. */
        val pausedAt: Long? = null,
        val selected: LogRow.Line? = null,
        val sourcesOpen: Boolean = false,
        val notice: LogsNotice? = null,
    )

    /** One follow: a change of [previous] reads another log, a retry continues the same one. */
    private data class Run(val previous: Boolean, val attempt: Int)

    /** The newest state of a run. Not a data class: comparing two buffers line by line would be wasted work. */
    private class Latest(val run: Run, val state: LogsState)

    private val view = MutableStateFlow(
        View(
            previous = savedState.get<Boolean>(PREVIOUS_KEY) ?: args.options.previous,
            timestamps = savedState.get<Boolean>(TIMESTAMPS_KEY) ?: args.options.timestamps,
            filter = savedState.get<String>(FILTER_KEY).orEmpty(),
            wrap = savedState.get<Boolean>(WRAP_KEY),
            following = savedState.get<Boolean>(FOLLOW_KEY) ?: true,
        ),
    )
    private val choice = MutableStateFlow(LogSourceChoice(restore(INCLUDED_KEY), restore(EXCLUDED_KEY)))
    private val attempts = MutableStateFlow(0)
    private val latest = MutableStateFlow<Latest?>(null)

    private val runs: Flow<Run> = combine(view.map { it.previous }.distinctUntilChanged(), attempts) { previous, attempt ->
        Run(previous, attempt)
    }

    private val follow: Flow<LogsState> = runs.flatMapLatest { run ->
        flow {
            // A new collection of the same run is a return from the background; a new attempt is a retry. Another log
            // (previous or current) starts with an empty buffer.
            val resume = latest.value?.takeIf { it.run.previous == run.previous }?.let { before ->
                LogResume(before.state, if (before.run == run) LogMarker.Resumed else LogMarker.Reconnected)
            }
            val options = args.options.copy(previous = run.previous, timestamps = false)
            emitAll(
                followLogs(args.cluster, args.target, options, choice, resume, limits).onEach { state ->
                    latest.value = Latest(run, state)
                    val newest = state.entries.lastOrNull()?.seq
                    // Follow restored as paused has no position yet: the first lines it gets are the old ones.
                    if (newest != null) view.update { if (!it.following && it.pausedAt == null) it.copy(pausedAt = newest) else it }
                },
            )
        }
    }

    /** A failure only the user can resolve opens the login or the server trust once ([FailurePrompt]). */
    private val prompt = FailurePrompt(navigator)

    val state: StateFlow<LogsScreenState> = combine(follow, view, choice) { follow, view, choice -> build(follow, view, choice) }
        .flowOn(computation)
        .onEach { screen ->
            val resolvable = screen.resolvable
            when {
                resolvable != null -> prompt.failed(args.cluster, resolvable)
                screen.content == LogsContent.LINES -> prompt.recovered()
            }
        }
        .combine(clusterCode) { screen, code -> screen.copy(cluster = code) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initial())

    fun onIntent(intent: LogsIntent) {
        when (intent) {
            is LogsIntent.FilterChanged -> updateView { it.copy(filter = intent.text) }
            is LogsIntent.ToggleSource -> toggle(intent.source)
            LogsIntent.ToggleTimestamps -> updateView { it.copy(timestamps = !it.timestamps) }
            LogsIntent.TogglePrevious -> updateView { it.copy(previous = !it.previous, pausedAt = null, selected = null) }
            is LogsIntent.ToggleWrap -> updateView { it.copy(wrap = !intent.wrapping) }
            LogsIntent.Pause -> updateView { view ->
                if (!view.following) view else view.copy(following = false, pausedAt = latest.value?.state?.entries?.lastOrNull()?.seq)
            }
            LogsIntent.Follow -> updateView { it.copy(following = true, pausedAt = null) }
            // The row itself: one that is being read stays on the screen when the buffer let go of it.
            is LogsIntent.OpenLine -> updateView { it.copy(selected = intent.row) }
            LogsIntent.CloseLine -> updateView { it.copy(selected = null) }
            LogsIntent.OpenSources -> updateView { it.copy(sourcesOpen = true) }
            LogsIntent.CloseSources -> updateView { it.copy(sourcesOpen = false) }
            LogsIntent.DismissNotice -> updateView { it.copy(notice = null) }
            LogsIntent.Retry -> attempts.update { it + 1 }
            LogsIntent.Resolve -> state.value.resolvable?.let(::resolve)
        }
    }

    /** Local network access is asked in place; its renewal reopens the streams. Every other failure has its screen. */
    private fun resolve(failure: KubeFailure) {
        if (failure.resolution == FailureResolution.LOCAL_NETWORK) {
            viewModelScope.launch { requestLocalNetworkAccess(args.cluster) }
        } else {
            Route.resolving(args.cluster, failure)?.let(navigator::drill)
        }
    }

    private fun updateView(change: (View) -> View) {
        val next = view.updateAndGet(change)
        savedState[PREVIOUS_KEY] = next.previous
        savedState[TIMESTAMPS_KEY] = next.timestamps
        savedState[FILTER_KEY] = next.filter
        savedState[WRAP_KEY] = next.wrap
        savedState[FOLLOW_KEY] = next.following
    }

    /**
     * Shows a hidden or over-cap source, or hides a shown one. A shown source joins the user's picks, which come first
     * within the cap; when the picks alone fill the cap, the screen says so instead of dropping one silently.
     */
    private fun toggle(source: LogSource) {
        val item = state.value.sources.firstOrNull { it.source == source } ?: return
        val current = choice.value
        val picks = current.included.count { picked -> state.value.sources.any { it.source == picked && it.followed } }
        val roomForPick = picks < limits.maxSources
        val next = when {
            source in current.excluded -> current.copy(
                excluded = current.excluded - source,
                included = if (roomForPick && item.condition != SourceCondition.REMOVED) current.included + source else current.included,
            )
            item.condition == SourceCondition.OVER_CAP -> if (roomForPick) current.copy(included = current.included + source) else null
            else -> current.copy(included = current.included - source, excluded = current.excluded + source)
        }
        if (next == null) {
            updateView { it.copy(notice = LogsNotice.CapReached) }
            return
        }
        choice.value = next
        savedState[INCLUDED_KEY] = ArrayList(next.included.map { it.key() })
        savedState[EXCLUDED_KEY] = ArrayList(next.excluded.map { it.key() })
        if (state.value.notice != null) updateView { it.copy(notice = null) }
    }

    private fun build(follow: LogsState, view: View, choice: LogSourceChoice): LogsScreenState {
        val statuses = follow.sources.sortedBy { it.index }
        val styles = statuses.associate { it.source to SourceStyle(SourceTags.tag(it.podIndex, it.containerIndex), it.index) }
        val labels = SourceTags.labels(statuses.map { it.source })
        val sources = statuses.map { status ->
            SourceItem(
                source = status.source,
                style = styles.getValue(status.source),
                label = labels.getValue(status.source),
                condition = conditionOf(status, choice),
                init = status.init,
                failure = when (val state = status.state) {
                    is LogSourceState.Failed -> state.failure
                    is LogSourceState.Retrying -> state.failure
                    else -> null
                },
            )
        }
        val hidden = choice.excluded
        val needle = view.filter.trim()
        val pausedAt = if (view.following) null else view.pausedAt
        val rows = ArrayList<LogRow>(follow.entries.size)
        var shownLines = 0
        var newLines = 0
        for (entry in follow.entries) {
            when (entry) {
                is LogEntry.Line -> {
                    if (entry.source in hidden) continue
                    shownLines++
                    if (needle.isNotEmpty() && !entry.line.text.contains(needle, ignoreCase = true)) continue
                    rows += LogRow.Line(entry.seq, entry.line, styles[entry.source])
                    if (pausedAt != null && entry.seq > pausedAt) newLines++
                }
                is LogEntry.Marker -> {
                    // A filter asks for matching lines; markers about the follow would only get in the way.
                    if (needle.isNotEmpty() || entry.source in hidden) continue
                    rows += LogRow.Marker(entry.seq, entry.marker, entry.source, entry.pod, entry.at, entry.source?.let(styles::get))
                }
            }
        }
        return LogsScreenState(
            cluster = args.clusterLabel,
            target = args.target,
            previous = view.previous,
            timestamps = view.timestamps,
            wrap = view.wrap,
            filter = view.filter,
            following = view.following,
            phase = follow.phase,
            sources = sources,
            rows = rows,
            shownLines = shownLines,
            newLines = newLines,
            maxSources = follow.limits.maxSources,
            notYetMinutes = follow.limits.notYetFor.inWholeMinutes.toInt(),
            selected = view.selected,
            sourcesOpen = view.sourcesOpen,
            notice = view.notice,
        )
    }

    private fun conditionOf(status: LogSourceStatus, choice: LogSourceChoice): SourceCondition = when {
        status.state == LogSourceState.Removed -> SourceCondition.REMOVED
        status.source in choice.excluded -> SourceCondition.HIDDEN
        status.overCap -> SourceCondition.OVER_CAP
        else -> when (val state = status.state) {
            LogSourceState.Idle, LogSourceState.Connecting -> SourceCondition.CONNECTING
            LogSourceState.Streaming -> SourceCondition.STREAMING
            is LogSourceState.Retrying -> when (state.failure) {
                is LogFailure.WaitingToStart -> SourceCondition.WAITING
                LogFailure.PreviousNotAvailableYet -> SourceCondition.NOT_YET
                else -> SourceCondition.RECONNECTING
            }
            LogSourceState.Complete -> SourceCondition.COMPLETE
            is LogSourceState.Failed ->
                if (state.failure == LogFailure.NoPreviousContainer) SourceCondition.NO_PREVIOUS else SourceCondition.FAILED
            LogSourceState.Removed -> SourceCondition.REMOVED
        }
    }

    private fun initial(): LogsScreenState = view.value.let { view ->
        LogsScreenState(
            cluster = args.clusterLabel,
            target = args.target,
            previous = view.previous,
            timestamps = view.timestamps,
            wrap = view.wrap,
            filter = view.filter,
            following = view.following,
            maxSources = limits.maxSources,
            notYetMinutes = limits.notYetFor.inWholeMinutes.toInt(),
        )
    }

    /** Sources are saved as `pod/container`: the namespace is the target's, and neither name may contain a slash. */
    private fun LogSource.key(): String = "$pod/$container"

    private fun restore(key: String): Set<LogSource> = savedState.get<List<String>>(key).orEmpty().mapNotNull { saved ->
        val pod = saved.substringBefore('/', "")
        val container = saved.substringAfter('/', "")
        if (pod.isEmpty() || container.isEmpty()) null else LogSource(args.target.namespace, pod, container)
    }.toSet()

    private companion object {
        const val PREVIOUS_KEY = "logs.previous"
        const val TIMESTAMPS_KEY = "logs.timestamps"
        const val FILTER_KEY = "logs.filter"
        const val WRAP_KEY = "logs.wrap"
        const val FOLLOW_KEY = "logs.follow"
        const val INCLUDED_KEY = "logs.included"
        const val EXCLUDED_KEY = "logs.excluded"

        /** Long enough to survive a rotation without reconnecting, short enough that the background stops the streams. */
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
