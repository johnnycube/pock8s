package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.edit.LineDiff
import io.github.johnnycube.pock8s.domain.edit.SideBySide
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmRevisionEntry
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import io.github.johnnycube.pock8s.navigation.Route
import kotlin.time.Instant

data class HelmReleaseArgs(
    val cluster: ClusterId,
    val namespace: String,
    val release: String,
    /** The revision to open, or null for the newest. */
    val revision: Int? = null,
    val clusterLabel: String? = null,
) {
    companion object {
        fun of(route: Route.HelmRelease, clusterLabel: String? = null): HelmReleaseArgs =
            HelmReleaseArgs(route.cluster, route.namespace, route.release, route.revision, clusterLabel)
    }
}

enum class HelmTab { OVERVIEW, HISTORY, MANIFEST, VALUES, DIFF }

enum class HelmDiffView { UNIFIED, SIDE_BY_SIDE }

/** The revisions of the release, newest first, from labels only. */
sealed interface HelmHistoryState {
    data object Loading : HelmHistoryState

    data class Ready(val entries: List<HelmRevisionEntry>, val unreadable: Int, val more: Boolean) : HelmHistoryState

    data class Failed(val failure: KubeFailure) : HelmHistoryState
}

/** One revision as read: one GET of its storage Secret, decoded, the manifest sealed. */
sealed interface HelmReadState {
    data object Loading : HelmReadState

    data class Read(val release: HelmRelease) : HelmReadState

    data class Refused(val refusal: HelmRefusal) : HelmReadState

    data class Failed(val failure: KubeFailure) : HelmReadState
}

sealed interface HelmDiffState {
    /** No pair: the newer side is the oldest revision, or the history that names the others is not known. */
    data object None : HelmDiffState

    data class Loading(val from: Int, val to: Int) : HelmDiffState

    /** [diff]'s lines, and the same paired for two columns. */
    data class Shown(val diff: HelmRevisionDiff.Shown, val sideBySide: List<SideBySide>) : HelmDiffState {
        companion object {
            fun of(diff: HelmRevisionDiff.Shown): Shown = Shown(diff, LineDiff.sideBySide(diff.lines))
        }
    }

    data class NotCompared(val diff: HelmRevisionDiff) : HelmDiffState
}

/** What the release screen draws. Nothing of a value is in it but [reveal]'s, which is never saved. */
@Immutable
data class HelmReleaseState(
    /** Null while it is not known, as after a restore. */
    val clusterLabel: String?,
    val namespace: String,
    val release: String,
    val tab: HelmTab = HelmTab.OVERVIEW,
    val history: HelmHistoryState = HelmHistoryState.Loading,
    /** The revision shown; null until the history named the newest. */
    val revision: Int? = null,
    val read: HelmReadState = HelmReadState.Loading,
    val reveal: HelmRevealModel = HelmRevealModel(),
    val diff: HelmDiffState = HelmDiffState.None,
    /** The newer side of the diff, once the Diff tab asked for one: the shown revision or the one chosen in the history. */
    val diffTo: Int? = null,
    /** The older side compared with [diffTo]: the one before it, or the one chosen ([HelmReleaseIntent.CompareWith]). */
    val diffFrom: Int? = null,
    val diffView: HelmDiffView = HelmDiffView.UNIFIED,
    val now: Instant = Instant.fromEpochSeconds(0),
    /** When the server gave the history and the revision shown; null while there is no answer. */
    val historyAt: Instant? = null,
    val readAt: Instant? = null,
) {
    /** The age that the page tells: of the history on its tab, else of the revision shown. */
    val answeredAt: Instant? get() = if (tab == HelmTab.HISTORY) historyAt else readAt

    val loading: Boolean get() = read == HelmReadState.Loading

    /** Why the revision shown, or else the history, could not be read. */
    val failure: KubeFailure? get() = (read as? HelmReadState.Failed)?.failure ?: (history as? HelmHistoryState.Failed)?.failure

    val shown: HelmRelease? get() = (read as? HelmReadState.Read)?.release

    /** The entries of the history, or none while it loads or failed. */
    val entries: List<HelmRevisionEntry> get() = (history as? HelmHistoryState.Ready)?.entries.orEmpty()

    /** The history says that no revision comes after the one shown; false while it is not known. */
    val isNewest: Boolean get() = entries.isNotEmpty() && entries.maxOf { it.revision } == shown?.entry?.revision

    /** The revision before [revision] in the history: what Diff compares it with by default. */
    fun previous(of: Int?): Int? = of?.let { revision -> entries.map { it.revision }.filter { it < revision }.maxOrNull() }

    /** The revisions the diff's newer side can be compared with: every older one the history knows, newest first. */
    val comparable: List<Int> get() = diffTo?.let { to -> entries.map { it.revision }.filter { it < to }.sortedDescending() }.orEmpty()
}

sealed interface HelmReleaseIntent {
    data class SelectTab(val tab: HelmTab) : HelmReleaseIntent

    /** Show another revision: its read replaces the one shown, and an open reveal ends. */
    data class SelectRevision(val revision: Int) : HelmReleaseIntent

    /** Compare [revision] with the one before it, on the Diff tab. */
    data class DiffWithPrevious(val revision: Int) : HelmReleaseIntent

    /** Compare the diff's newer side with the older revision [from], for example the last one known to work. */
    data class CompareWith(val from: Int) : HelmReleaseIntent

    data class ChooseDiffView(val view: HelmDiffView) : HelmReleaseIntent

    /** Refresh, or Try again after a failure: the history and the revision shown are read again, and an open reveal ends. */
    data object Retry : HelmReleaseIntent

    data object Resolve : HelmReleaseIntent

    /** Show the values, the notes and the chart's defaults: a verification for the storage Secret first. */
    data object ShowValues : HelmReleaseIntent

    data object HideValues : HelmReleaseIntent

    data object ToggleNotes : HelmReleaseIntent

    data object ToggleDefaults : HelmReleaseIntent

    /** The Flux HelmRelease that applies this release: its detail, read-only. */
    data object OpenOwner : HelmReleaseIntent
}
