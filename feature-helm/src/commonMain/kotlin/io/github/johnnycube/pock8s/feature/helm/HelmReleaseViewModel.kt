package io.github.johnnycube.pock8s.feature.helm

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmReleaseRead
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import io.github.johnnycube.pock8s.navigation.FailurePrompt
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * One Helm release: its history from labels, one revision read and decoded with its manifest sealed, the diff of two
 * revisions' sealed manifests, and the values, notes and chart defaults behind the reveal of the revision's storage
 * Secret.
 *
 * - Only the tab, the revision and the diff's two sides are saved; never a value. A restored screen reads again and
 *   shows the values closed.
 * - The reveal ([HelmRevealSession]) opens on the Values tab only and ends at Hide, at another tab, when another revision is
 *   shown and when the screen is left: another route on top of the one it was opened under (Back, a drill, the palette) or
 *   [onCleared]. The two minutes, the lock and the background end it without the screen, and the grant wipes the values.
 * - The diff runs on [computation]: two decodings one after the other and a bounded line diff.
 * - Nothing is sent but reads; a rollback is a command to copy (the release's `rollbackCommand`).
 */
class HelmReleaseViewModel(
    private val args: HelmReleaseArgs,
    private val useCases: HelmUseCases,
    private val navigator: Navigator,
    private val savedState: SavedStateHandle,
    private val clock: Clock,
    ages: Flow<Instant>,
    private val computation: CoroutineDispatcher,
    scope: CoroutineScope,
    revealTicks: Flow<Unit>,
) : ViewModel(scope) {
    private val prompt = FailurePrompt(navigator)
    private val reveal = HelmRevealSession(
        args.cluster,
        { cluster, ref, uid -> useCases.requestSecretReveal(cluster, ref, uid) },
        { grant -> useCases.revealHelmValues(grant) },
        viewModelScope,
        revealTicks,
    )
    private val mutable = MutableStateFlow(
        HelmReleaseState(
            clusterLabel = args.clusterLabel,
            namespace = args.namespace,
            release = args.release,
            tab = savedState.get<String>(TAB_KEY)?.let { saved -> HelmTab.entries.firstOrNull { it.name == saved } } ?: HelmTab.OVERVIEW,
            revision = savedState.get<Int>(REVISION_KEY) ?: args.revision,
            now = clock.now(),
        ),
    )
    val state: StateFlow<HelmReleaseState> = mutable.asStateFlow()
    private var reading: Job? = null
    private var diffing: Job? = null

    /** The route on top when the reveal was asked for; another one on top ends it. Rotation keeps the stack and the reveal. */
    private var revealedAt: Route? = null

    init {
        viewModelScope.launch { ages.collect { now -> mutable.update { it.copy(now = now) } } }
        viewModelScope.launch {
            useCases.observeClusters.code(args.cluster, args.clusterLabel).collect { code ->
                mutable.update { it.copy(clusterLabel = code) }
            }
        }
        viewModelScope.launch { reveal.state.collect { model -> mutable.update { it.copy(reveal = model) } } }
        viewModelScope.launch {
            navigator.stack.collect { stack ->
                val at = revealedAt ?: return@collect
                if (stack.top != at) endReveal()
            }
        }
        load()
    }

    fun onIntent(intent: HelmReleaseIntent) {
        when (intent) {
            is HelmReleaseIntent.SelectTab -> selectTab(intent.tab)
            is HelmReleaseIntent.SelectRevision -> selectRevision(intent.revision)
            is HelmReleaseIntent.DiffWithPrevious -> {
                savedState[DIFF_KEY] = intent.revision
                savedState.remove<Int>(DIFF_FROM_KEY)
                selectTab(HelmTab.DIFF)
                diff(intent.revision)
            }
            is HelmReleaseIntent.CompareWith -> state.value.diffTo?.let { to ->
                if (intent.from !in state.value.comparable) return@let
                savedState[DIFF_KEY] = to
                savedState[DIFF_FROM_KEY] = intent.from
                diff(to)
            }
            is HelmReleaseIntent.ChooseDiffView -> mutable.update { it.copy(diffView = intent.view) }
            HelmReleaseIntent.Retry -> refresh()
            HelmReleaseIntent.Resolve -> state.value.failure?.let(::resolve)
            HelmReleaseIntent.ShowValues -> showValues()
            HelmReleaseIntent.HideValues -> endReveal()
            HelmReleaseIntent.ToggleNotes -> reveal.toggleNotes()
            HelmReleaseIntent.ToggleDefaults -> reveal.toggleDefaults()
            HelmReleaseIntent.OpenOwner -> (state.value.shown?.owner as? HelmOwner.Flux)?.let {
                navigator.drill(Route.Detail(args.cluster, it.ref))
            }
        }
    }

    /** The values of the revision shown, on the Values tab only: the reveal names exactly its storage Secret and uid. */
    private fun showValues() {
        if (state.value.tab != HelmTab.VALUES) return
        val shown = state.value.shown ?: return
        if (revealedAt == null) revealedAt = navigator.stack.value.top
        reveal.show(shown.entry.secret, shown.uid)
    }

    private fun endReveal() {
        revealedAt = null
        reveal.end()
    }

    private fun selectTab(tab: HelmTab) {
        // The values are drawn on their tab only: leaving it ends the reveal, as the Secret detail's tabs do.
        if (tab != HelmTab.VALUES) endReveal()
        savedState[TAB_KEY] = tab.name
        mutable.update { it.copy(tab = tab) }
        if (tab == HelmTab.DIFF && state.value.diff == HelmDiffState.None) diff(savedState.get<Int>(DIFF_KEY) ?: state.value.revision)
    }

    /**
     * The page read again. The values shown belong to the read they were verified for, so they close; a diff on another tab than
     * the one open is computed again when its tab opens, between the same two revisions.
     */
    private fun refresh() {
        endReveal()
        if (state.value.tab != HelmTab.DIFF) {
            diffing?.cancel()
            mutable.update { it.copy(diff = HelmDiffState.None, diffTo = null, diffFrom = null) }
        }
        load()
    }

    /** The history first, then the revision asked for or the newest. */
    private fun load() {
        reading?.cancel()
        mutable.update { it.copy(history = HelmHistoryState.Loading, historyAt = null, read = HelmReadState.Loading, readAt = null) }
        reading = viewModelScope.launch {
            when (val history = useCases.readHelmHistory(args.cluster, args.namespace, args.release)) {
                is Outcome.Failure -> {
                    prompt.failed(args.cluster, history.failure)
                    mutable.update { it.copy(history = HelmHistoryState.Failed(history.failure)) }
                }
                is Outcome.Success -> {
                    val page = history.value
                    mutable.update {
                        it.copy(history = HelmHistoryState.Ready(page.entries, page.unreadable, page.more), historyAt = clock.now())
                    }
                }
            }
            val revision = state.value.revision ?: state.value.entries.firstOrNull()?.revision
            if (revision == null) {
                // No revision is known: the history failed, or names none of this release.
                val failure = (state.value.history as? HelmHistoryState.Failed)?.failure ?: KubeFailure.NotFound(null)
                mutable.update { it.copy(read = HelmReadState.Failed(failure)) }
                return@launch
            }
            read(revision)
        }
    }

    private fun selectRevision(revision: Int) {
        if (revision == state.value.revision && state.value.read !is HelmReadState.Failed) return
        endReveal()
        // The diff follows the revision shown, unless one was asked for from the history.
        savedState.remove<Int>(DIFF_KEY)
        savedState.remove<Int>(DIFF_FROM_KEY)
        diffing?.cancel()
        mutable.update { it.copy(diff = HelmDiffState.None, diffTo = null, diffFrom = null) }
        reading?.cancel()
        reading = viewModelScope.launch { read(revision) }
    }

    private suspend fun read(revision: Int) {
        savedState[REVISION_KEY] = revision
        mutable.update { it.copy(revision = revision, read = HelmReadState.Loading, readAt = null) }
        val read = withContext(computation) { useCases.readHelmRelease(args.cluster, args.namespace, args.release, revision) }
        val shown = when (read) {
            is HelmReleaseRead.Read -> HelmReadState.Read(read.release).also { prompt.recovered() }
            is HelmReleaseRead.Refused -> HelmReadState.Refused(read.refusal)
            is HelmReleaseRead.Failed -> HelmReadState.Failed(read.failure).also { prompt.failed(args.cluster, read.failure) }
        }
        mutable.update { it.copy(read = shown, readAt = if (shown is HelmReadState.Read) clock.now() else null) }
        if (state.value.tab == HelmTab.DIFF) diff(savedState.get<Int>(DIFF_KEY) ?: revision)
    }

    /**
     * [to] against the older revision chosen for it ([HelmReleaseIntent.CompareWith]), else the one before it; none when it is
     * the oldest the history knows.
     */
    private fun diff(to: Int?) {
        diffing?.cancel()
        val chosen = savedState.get<Int>(DIFF_FROM_KEY)?.takeIf { from ->
            to != null && from < to && state.value.entries.any { it.revision == from }
        }
        val from = chosen ?: state.value.previous(to)
        if (to == null || from == null) {
            mutable.update { it.copy(diff = HelmDiffState.None, diffTo = to, diffFrom = null) }
            return
        }
        mutable.update { it.copy(diff = HelmDiffState.Loading(from, to), diffTo = to, diffFrom = from) }
        diffing = viewModelScope.launch {
            val diff = withContext(computation) { useCases.diffHelmRevisions(args.cluster, args.namespace, args.release, from, to) }
            mutable.update {
                it.copy(diff = if (diff is HelmRevisionDiff.Shown) HelmDiffState.Shown.of(diff) else HelmDiffState.NotCompared(diff))
            }
        }
    }

    private fun resolve(failure: KubeFailure) {
        if (failure.resolution == FailureResolution.LOCAL_NETWORK) {
            viewModelScope.launch {
                useCases.requestLocalNetworkAccess(args.cluster)
                load()
            }
        } else {
            Route.resolving(args.cluster, failure)?.let(navigator::drill)
        }
    }

    /** The screen left for good: the reveal ends and its values are wiped. */
    override fun onCleared() {
        endReveal()
        super.onCleared()
    }

    private companion object {
        const val TAB_KEY = "helm.tab"
        const val REVISION_KEY = "helm.revision"
        const val DIFF_KEY = "helm.diffTo"
        const val DIFF_FROM_KEY = "helm.diffFrom"
    }
}
