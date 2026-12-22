package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Each time the session of a cluster has to be opened again ([ClusterSessions.revisions]): after a pin, a login, a
 * consent, changed connection settings, a lock or an unlock. Not at the start. A screen that reads once on a tap and not
 * through a flow, such as Apply, reads again here after a failure, as the flows of the other cluster screens open again
 * by themselves.
 */
@Inject
class ObserveSessionRenewals(private val sessions: ClusterSessions) {
    operator fun invoke(cluster: ClusterId): Flow<SessionRenewal> = flow {
        var last: Pair<Long, Long>? = null
        sessions.revisions.collect { revisions ->
            val now = revisions.of(cluster) to revisions.resolutionsOf(cluster)
            val before = last
            last = now
            if (before != null && now.first != before.first) emit(SessionRenewal(resolved = now.second != before.second))
        }
    }
}

/**
 * One renewal of a cluster's session. [resolved] when a login, a consent or a new or accepted CA pin brought it, so a
 * failure the trust or login screen was opened for is over; not for a lock, an unlock or changed connection settings.
 */
data class SessionRenewal(val resolved: Boolean)
