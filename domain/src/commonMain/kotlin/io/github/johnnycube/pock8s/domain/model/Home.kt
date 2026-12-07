package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.status.HealthInput
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * One object as Home reads it: who it is, what `HealthRules` needs to judge it, and since when its readiness is what
 * it is ([since], the last transition of the kind's readiness condition; null when the object has none).
 */
data class ObservedHealth(val ref: ObjectRef, val input: HealthInput, val since: Instant? = null)

/**
 * One bounded page of a kind. [remaining] is what the server says it left out (`remainingItemCount`), null when it
 * does not say; [more] is true when there is a next page at all.
 */
data class HealthSample(val objects: List<ObservedHealth>, val remaining: Long? = null, val more: Boolean = false)

/** One row of "Needs attention". Lives in memory only: object names are never written to the database. */
data class AttentionItem(val cluster: ClusterId, val ref: ObjectRef, val verdict: HealthVerdict, val since: Instant? = null)

/** [ready] counts nodes whose `Ready` condition is true, cordoned ones included: a cordoned node runs its pods. */
data class NodeCount(val ready: Int, val total: Int)

/**
 * What a summary could not look at. A summary with gaps is partial, and Home says which part is missing instead of
 * showing a smaller number as if it were the whole cluster (spec, "RBAC-aware UI": nothing is hidden silently).
 */
sealed interface SummaryGap {
    val kind: GroupKind

    /** The cluster refused the list, cluster-wide and in the fallback namespace. Nothing of [kind] was checked. */
    data class Forbidden(override val kind: GroupKind, val failure: KubeFailure.Forbidden) : SummaryGap

    /** The cluster refused the cluster-wide list ([failure]); [kind] was checked in [namespace] only. */
    data class NamespaceOnly(override val kind: GroupKind, val namespace: String, val failure: KubeFailure.Forbidden) : SummaryGap

    /**
     * The cluster holds more of [kind] than one page: [checked] of [total] were read, [total] being null when the
     * server did not say how many. [notRunning] more came from the page of pods that are not running, read after the
     * first page so that pending and failed pods show on a large cluster too.
     */
    data class Truncated(override val kind: GroupKind, val checked: Int, val total: Long?, val notRunning: Int = 0) : SummaryGap

    /** The list failed for another reason, for example it did not answer in time. */
    data class Failed(override val kind: GroupKind, val failure: KubeFailure) : SummaryGap
}

/**
 * One cluster as Home shows it after a refresh. [attention] is sorted, most urgent first, and capped by
 * [SummaryPolicy.maxAttention]; [failed] and [warnings] count everything that was found, capped or not.
 */
data class ClusterSummary(
    val checkedAt: Instant,
    val serverVersion: String,
    /** How long the cluster took to answer the first request, connection setup included when Home had to connect. */
    val latency: Duration,
    /** Null when nodes could not be read. */
    val nodes: NodeCount?,
    val attention: List<AttentionItem>,
    val failed: Int,
    val warnings: Int,
    val gaps: List<SummaryGap> = emptyList(),
) {
    val partial: Boolean get() = gaps.isNotEmpty()

    /** The state of the cluster's row: the worst thing found, healthy when nothing needs attention. */
    val state: HealthState get() = attention.maxByOrNull { it.verdict.state.severity }?.verdict?.state ?: HealthState.HEALTHY

    fun lastKnown(): LastKnownSummary = LastKnownSummary(checkedAt, serverVersion, nodes, failed, warnings, partial)

    companion object {
        /** A real version is about fifteen characters, `v1.31.2-eks-7f9249a` nineteen. The database's column holds this many. */
        const val MAX_VERSION_LENGTH: Int = 64

        /**
         * The version a cluster reports, cut to [MAX_VERSION_LENGTH] code points: it is the one text from a cluster that
         * Home keeps and shows in a table cell. A surrogate pair is kept whole or not at all.
         */
        fun versionOf(reported: String): String {
            var end = 0
            var points = 0
            while (end < reported.length && points < MAX_VERSION_LENGTH) {
                end += if (reported[end].isHighSurrogate() && end + 1 < reported.length && reported[end + 1].isLowSurrogate()) 2 else 1
                points++
            }
            return reported.substring(0, end)
        }
    }
}

/**
 * What is kept of a summary across restarts, to show an unreachable cluster "calmly with last known data": numbers and
 * a time. No object name, no namespace, no reason text (spec, "Persistence": the database holds no resource data).
 */
data class LastKnownSummary(
    val checkedAt: Instant,
    val serverVersion: String,
    val nodes: NodeCount?,
    val failed: Int,
    val warnings: Int,
    val partial: Boolean = false,
)

/**
 * The cost limits of one summary (spec, "Home across clusters").
 *
 * A cluster that has not answered its first request within [reachTimeout] is reported as timed out; that bounds how
 * long an unreachable cluster keeps its row busy. Each list then has [readTimeout]; the lists run side by side, so a
 * reachable cluster is done within [readTimeout] of getting its place among [parallelReads]. A list is one page of [pageLimit]
 * objects and never follows the continue token, so a cluster with 20 000 pods costs the same as one with 500.
 *
 * The limit of [parallelReads] covers the lists only, the expensive part in bytes and in memory: at most that many
 * clusters read their lists at the same time, and a cluster waiting for its turn has not started its [readTimeout].
 * The session gate (with the first-contact probe of a server not pinned yet) and `/version` are not counted against
 * it and run for every cluster at once: they are tiny, and an unreachable cluster holding a place for [reachTimeout]
 * would make the others wait, which is what Home must never do.
 */
data class SummaryPolicy(
    val reachTimeout: Duration = 4.seconds,
    val readTimeout: Duration = 8.seconds,
    val pageLimit: Int = 500,
    val maxAttention: Int = 50,
    val parallelReads: Int = 4,
) {
    companion object {
        val Default: SummaryPolicy = SummaryPolicy()
    }
}
