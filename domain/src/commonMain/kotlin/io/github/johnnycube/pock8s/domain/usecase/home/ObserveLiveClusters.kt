package io.github.johnnycube.pock8s.domain.usecase.home

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The clusters the user has a session to right now, at most three. Home asks these when it opens, next to the pinned
 * ones: the connection is there already, so asking opens nothing new (spec, "Home across clusters": the app does not
 * connect to every cluster at cold start).
 */
@Inject
class ObserveLiveClusters(private val sessions: ClusterSessions) {
    operator fun invoke(): Flow<Set<ClusterId>> = sessions.live.map { live -> live.map { it.clusterId }.toSet() }.distinctUntilChanged()
}
