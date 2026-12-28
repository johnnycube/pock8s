package io.github.johnnycube.pock8s.feature.shell.home

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.home.AttentionRules
import io.github.johnnycube.pock8s.domain.usecase.home.ObserveLastKnownSummaries
import io.github.johnnycube.pock8s.domain.usecase.home.ObserveLiveClusters
import io.github.johnnycube.pock8s.domain.usecase.home.RefreshClusterSummaries
import io.github.johnnycube.pock8s.domain.usecase.home.SummaryResult
import io.github.johnnycube.pock8s.ui.time.ageTicker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.TimeSource

/** The use cases of Home, provided by the app graph like the shell's. */
class HomeUseCases(
    val observeClusters: ObserveClusters,
    val observeLastKnown: ObserveLastKnownSummaries,
    val observeLiveClusters: ObserveLiveClusters,
    val refresh: RefreshClusterSummaries,
    val addDemoCluster: AddDemoCluster,
    val openDemoCluster: OpenDemoCluster,
    /** Monotonic, for "asked a moment ago": it must not follow a changed system clock. */
    val timeSource: TimeSource.WithComparableMarks,
) {
    fun viewModel(
        savedState: SavedStateHandle = SavedStateHandle(),
        clock: Clock = Clock.System,
        ages: Flow<Instant> = ageTicker(clock),
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): HomeViewModel = HomeViewModel(savedState, this, clock, ages, scope)
}

/**
 * Home across clusters. App-scoped like the shell's ViewModel, so what the clusters answered survives rotation,
 * resizing and a visit to a list.
 *
 * It asks clusters only when the user is looking: when Home opens, on a refresh, on the Check of one row. Nothing
 * runs on a timer and nothing in the background. When Home opens it asks the pinned clusters and those with a live
 * session, and not those it asked less than [REOPEN_AFTER] ago, so walking back and forth between a list and Home
 * costs no requests. It has no navigator: a cluster that needs a login or a trust decision is a state of its row, and
 * only the user's tap leads to the screen that resolves it.
 *
 * The answers hold object names and stay in this ViewModel's memory. After process death the rows start from the
 * numbers the database kept; the open feed is the one thing in the [SavedStateHandle].
 */
class HomeViewModel(
    private val savedState: SavedStateHandle,
    private val useCases: HomeUseCases,
    clock: Clock,
    ages: Flow<Instant>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private class Answer(
        val checking: Boolean = false,
        val summary: ClusterSummary? = null,
        val failure: KubeFailure? = null,
        /** When the cluster was last asked and said something, an answer or a failure. */
        val askedAt: ComparableTimeMark? = null,
    )

    private val answers = MutableStateFlow<Map<ClusterId, Answer>>(emptyMap())

    /** Parent of the running checks, so leaving Home stops them; the ViewModel outlives Home on the activity. */
    private val checks = SupervisorJob(viewModelScope.coroutineContext[Job])

    /**
     * Clusters whose check leaving Home cut short. A rotation leaves Home too, and must not lose a refresh of every
     * cluster (CONTRIBUTING.md: rotation keeps what is running), so the next opening asks these again.
     */
    private val cutShort = MutableStateFlow<Set<ClusterId>>(emptySet())
    private val asked = MutableStateFlow(false)

    /** Adding the demo cluster: a second tap while it runs starts nothing. */
    private var addingDemo: Job? = null
    private val demoFailed = MutableStateFlow(false)
    private val expanded = MutableStateFlow(savedState.get<Boolean>(KEY_EXPANDED) ?: false)

    val state: StateFlow<HomeState> = combine(
        answers,
        useCases.observeLastKnown().onStart { emit(emptyMap()) },
        useCases.observeClusters().onStart { emit(emptyList()) },
        expanded,
        ages.onStart { emit(clock.now()) },
        ::stateOf,
    ).combine(combine(asked, demoFailed, ::Pair)) { state, (byUser, noDemo) ->
        state.copy(asked = byUser, demoFailed = noDemo)
    }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), HomeState(feedExpanded = expanded.value, now = clock.now()))

    fun onIntent(intent: HomeIntent) {
        when (intent) {
            HomeIntent.Opened -> {
                asked.value = false
                viewModelScope.launch(checks) {
                    val pinned = useCases.observeClusters().first().filter { it.pinned }.map { it.id }
                    val live = useCases.observeLiveClusters().first()
                    val unfinished = cutShort.getAndUpdate { emptySet() }
                    launch { ask(unfinished) }
                    ask(pinned + live - unfinished, notAskedFor = REOPEN_AFTER)
                }
            }
            HomeIntent.Refresh -> {
                asked.value = true
                viewModelScope.launch(checks) { ask(useCases.observeClusters().first().map { it.id }) }
            }
            is HomeIntent.Check -> {
                if (answers.value.values.none { it.checking }) asked.value = false
                viewModelScope.launch(checks) { ask(listOf(intent.cluster)) }
            }
            is HomeIntent.ShowAll -> {
                expanded.value = intent.expanded
                savedState[KEY_EXPANDED] = intent.expanded
            }
            HomeIntent.TryDemo -> tryDemo()
            // A cancelled check is not an answer: the rows keep what they had, and the next opening asks again.
            HomeIntent.Left -> {
                checks.cancelChildren()
                demoFailed.value = false
            }
        }
    }

    /** The one place on Home that adds the demo, on the user's tap. The shell follows the new context to its list. */
    private fun tryDemo() {
        if (addingDemo?.isActive == true) return
        demoFailed.value = false
        addingDemo = viewModelScope.launch {
            val opened = useCases.addDemoCluster() is Outcome.Success && useCases.openDemoCluster() is Outcome.Success
            demoFailed.value = !opened
        }
    }

    /** Asks [clusters], leaving out those that are being asked right now and, with [notAskedFor], those asked that recently. */
    private suspend fun ask(clusters: Collection<ClusterId>, notAskedFor: Duration = Duration.ZERO) {
        val known = useCases.observeClusters().first().map { it.id }.toSet()
        val due = clusters.toSet().filter { id ->
            val answer = answers.value[id]
            id in known && answer?.checking != true && (answer?.askedAt?.let { it.elapsedNow() >= notAskedFor } ?: true)
        }
        if (due.isEmpty()) return
        answers.update { all ->
            all + due.associateWith { id -> (all[id] ?: Answer()).let { Answer(true, it.summary, it.failure, it.askedAt) } }
        }
        try {
            useCases.refresh(due).collect(::take)
        } finally {
            // A refresh that was cut short leaves no row busy for ever, and its clusters are asked when Home opens again.
            cutShort.update { cut -> cut + due.filter { answers.value[it]?.checking == true } }
            answers.update { all ->
                all.mapValues { (id, answer) ->
                    if (id in due && answer.checking) Answer(false, answer.summary, answer.failure, answer.askedAt) else answer
                }
            }
        }
    }

    private fun take(result: SummaryResult) {
        val now = useCases.timeSource.markNow()
        answers.update { all ->
            val before = all[result.cluster] ?: Answer()
            val next = when (val outcome = result.outcome) {
                is Outcome.Success -> Answer(summary = outcome.value, askedAt = now)
                is Outcome.Failure -> when (outcome.failure) {
                    // The app was locked, or a renewal closed the session half way: nothing was learned about the cluster,
                    // and it does not count as asked, so opening Home after the unlock asks it.
                    KubeFailure.VaultLocked, KubeFailure.SessionClosed -> Answer(false, before.summary, before.failure, before.askedAt)
                    else -> Answer(summary = before.summary, failure = outcome.failure, askedAt = now)
                }
            }
            all + (result.cluster to next)
        }
    }

    private fun stateOf(
        answers: Map<ClusterId, Answer>,
        lastKnown: Map<ClusterId, LastKnownSummary>,
        clusters: List<ClusterConfig>,
        expanded: Boolean,
        now: Instant,
    ): HomeState {
        val ids = clusters.map { it.id }.toSet()
        val statuses = (answers.keys + lastKnown.keys).filter { it in ids }.associateWith { id ->
            val answer = answers[id]
            ClusterStatus(answer?.checking == true, answer?.summary, answer?.failure, lastKnown[id])
        }
        val feed = statuses.values.flatMap { status ->
            val summary = status.summary ?: return@flatMap emptyList()
            summary.attention.map { FeedRow(it, stale = status.failure != null, checkedAt = summary.checkedAt) }
        }.sortedWith(compareBy(AttentionRules.order) { it.item })
        return HomeState(statuses, feed, expanded, clusters.filter { it.pinned }.map { it.id }.toSet(), now)
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val KEY_EXPANDED = "home.feed.expanded"

        /** Coming back to Home within this time shows what is there; a refresh is one pull away. */
        val REOPEN_AFTER = 1.minutes
    }
}
