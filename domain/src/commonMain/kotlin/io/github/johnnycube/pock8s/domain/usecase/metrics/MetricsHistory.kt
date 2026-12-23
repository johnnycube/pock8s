package io.github.johnnycube.pock8s.domain.usecase.metrics

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsagePoint
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Instant

/**
 * The sparklines of usage (M7-3): per cluster and object the last [MetricsLimits.HISTORY_POINTS] reads, in memory only,
 * never on disk.
 *
 * Only a detail starts a series, for the one object or workload it shows ([record]'s `start`). A list's reads and a
 * workload's pods add points only to series a detail started, so a list of thousands of pods neither pushes out the
 * series of the detail beside it nor builds thousands of series nobody looks at.
 *
 * Bounded twice: [MetricsLimits.HISTORY_POINTS] per series and [MetricsLimits.MAX_SERIES] series, the one written longest
 * ago dropped first. A series belongs to one session of its cluster ([ClusterSessions.revisions]): it watches them on
 * [scope], so a renewal drops that cluster's series and a lock, which moves every cluster's revision, drops every series
 * at once, not at the next read. Each call checks the revisions again, so nothing read before a lock is shown after it
 * even before the watcher ran.
 */
@Inject
@SingleIn(AppScope::class)
class MetricsHistory(private val sessions: ClusterSessions, scope: CoroutineScope) {
    private class Series(val revision: Long) {
        val points = ArrayDeque<UsagePoint>()
    }

    private val mutex = Mutex()
    private val series = LinkedHashMap<Pair<ClusterId, UsageKey>, Series>()
    private var lockGeneration = sessions.revisions.value.all

    init {
        scope.launch { sessions.revisions.collect { revisions -> mutex.withLock { prune(revisions) } } }
    }

    /**
     * Adds one point per entry of [usage], read at [at] in the current session of [cluster]. Only [start], the object a
     * detail shows, may begin a series; the other entries extend series that exist.
     */
    suspend fun record(cluster: ClusterId, at: Instant, usage: Map<UsageKey, Usage>, start: UsageKey? = null) = mutex.withLock {
        val revision = current(cluster)
        for ((key, value) in usage) {
            val id = cluster to key
            val old = series[id]?.takeIf { it.revision == revision }
            if (old == null && key != start) continue
            series.remove(id)
            val kept = old ?: Series(revision)
            val points = kept.points
            // A list and a detail on screen together read the same pod: one point per poll, the newest wins.
            if (points.isNotEmpty() && at - points.last().at < MetricsLimits.POLL_INTERVAL / 2) points.removeLast()
            points.addLast(UsagePoint(at, value))
            while (points.size > MetricsLimits.HISTORY_POINTS) points.removeFirst()
            series[id] = kept
        }
        while (series.size > MetricsLimits.MAX_SERIES) series.remove(series.keys.first())
    }

    /** The points of [key] in the current session of [cluster], oldest first. */
    suspend fun of(cluster: ClusterId, key: UsageKey): List<UsagePoint> = mutex.withLock {
        val revision = current(cluster)
        series[cluster to key]?.takeIf { it.revision == revision }?.points?.toList().orEmpty()
    }

    /** How many series are kept, for the tests: what a lock drops is gone from memory, not only hidden. */
    internal suspend fun size(): Int = mutex.withLock { series.size }

    /** The current revision of [cluster], after dropping what an earlier session or a lock left. */
    private fun current(cluster: ClusterId): Long {
        val revisions = sessions.revisions.value
        prune(revisions)
        return revisions.of(cluster)
    }

    /** Drops every series after a lock, and the series of a session that was renewed. */
    private fun prune(revisions: SessionRevisions) {
        if (revisions.all != lockGeneration) {
            series.clear()
            lockGeneration = revisions.all
        }
        series.entries.removeAll { (id, kept) -> kept.revision != revisions.of(id.first) }
    }
}
