package io.github.johnnycube.pock8s.domain.usecase.access

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * Forgets the cached permissions of a namespace, so the next check asks the server again: My Access calls it to
 * refresh. The cluster flows do the same on their own when the server answers 403 (`forgettingAccessOnDenial`). A
 * cluster without a live session has nothing cached.
 */
@Inject
class InvalidateAccess(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, namespace: String?) {
        sessions.live.value.firstOrNull { it.clusterId == cluster }?.accessCache?.invalidate(namespace)
    }
}
