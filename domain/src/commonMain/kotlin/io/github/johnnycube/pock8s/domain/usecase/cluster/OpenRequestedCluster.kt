package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterOpenMatch
import io.github.johnnycube.pock8s.domain.session.ClusterOpenRequests

/**
 * Takes the request another app made, if one waits, and finds its clusters. Null while the app is locked, when none
 * waits, when it is older than a minute, and when a lock or a newer request came while the clusters were read: the
 * newer one is taken next.
 */
@Inject
class OpenRequestedCluster(private val requests: ClusterOpenRequests, private val find: FindClustersByServer) {
    suspend operator fun invoke(): ClusterOpenAnswer? {
        val pending = requests.current() ?: return null
        val match = find(pending.request)
        return if (requests.claim(pending)) ClusterOpenAnswer(match, askFirst = pending.askFirst) else null
    }
}

/** A taken request. [askFirst]: it arrived while the user was in pock8s, unlocked, so a single match opens only on a yes. */
data class ClusterOpenAnswer(val match: ClusterOpenMatch, val askFirst: Boolean)
