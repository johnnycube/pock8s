package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.AttentionItem
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.usecase.home.readNothing
import kotlin.time.Instant

/**
 * What Home knows about the clusters beyond their configuration: the summaries and the merged "Needs attention" feed
 * (spec, "Home across clusters"). The clusters themselves, their order and which one is active come from the shell.
 */
@Immutable
data class HomeState(
    /** One entry per configured cluster once anything is known about it or it is being asked. */
    val clusters: Map<ClusterId, ClusterStatus> = emptyMap(),
    /** Every cluster's objects that need attention, most urgent first. */
    val feed: List<FeedRow> = emptyList(),
    val feedExpanded: Boolean = false,
    /** Clusters asked whenever Home opens. */
    val pinned: Set<ClusterId> = emptySet(),
    /** The time ages are counted from; a ticker moves it, no request does. */
    val now: Instant = Instant.DISTANT_PAST,
    /** The user asked for the checks that run: a pull or Refresh. Not Home that opened, and not one row, which says it itself. */
    val asked: Boolean = false,
    /** The user asked for the demo cluster and it could not be added. */
    val demoFailed: Boolean = false,
) {
    val refreshing: Boolean get() = clusters.values.any { it.checking }

    /** Clusters that have answered since the app started. One that could read none of its lists told nothing. */
    val answered: Int get() = clusters.values.count { it.fresh && it.summary?.readNothing == false }
}

/**
 * One cluster as Home knows it right now.
 *
 * [summary] is the last answer since the app started and holds the object names, so it lives in memory only.
 * [failure] says why the latest attempt got no answer; [summary], when there is one, is then what was known before.
 * [lastKnown] is what the database kept from an earlier run: numbers and a time. A locked app is not a state of a
 * cluster and leaves all of this as it was.
 */
@Immutable
data class ClusterStatus(
    val checking: Boolean = false,
    val summary: ClusterSummary? = null,
    val failure: KubeFailure? = null,
    val lastKnown: LastKnownSummary? = null,
) {
    /** The numbers to show: the newest that exist, from memory or from the database. */
    val known: LastKnownSummary? get() = summary?.lastKnown() ?: lastKnown

    /** True when the numbers are an answer of right now, not something remembered. */
    val fresh: Boolean get() = summary != null && failure == null
}

/** A row of the feed. [stale] rows come from a cluster that did not answer the latest attempt; [checkedAt] says as of when. */
@Immutable
data class FeedRow(val item: AttentionItem, val stale: Boolean, val checkedAt: Instant)

sealed interface HomeIntent {
    /** Home came on screen: asks the pinned clusters and those with a live session, unless they were asked a moment ago. */
    data object Opened : HomeIntent

    /** Pull to refresh or the Refresh button: asks every cluster. */
    data object Refresh : HomeIntent

    /** The Check action of one row: asks that cluster. */
    data class Check(val cluster: ClusterId) : HomeIntent

    data class ShowAll(val expanded: Boolean) : HomeIntent

    /** Without a cluster: adds the demo cluster and opens it. */
    data object TryDemo : HomeIntent

    /** Home left the screen, or the app went to the background: the checks still running stop. */
    data object Left : HomeIntent
}
