package io.github.johnnycube.pock8s.domain.usecase.access

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * Says when the permission answers of a cluster may have changed: once at the start, then after every invalidation
 * of its session's cache (a 403 at runtime, a refresh of My Access, a list that proved a denial stale). A screen that
 * disabled an action from a [CheckAccess] answer collects this and asks again, so it does not keep an answer the
 * cache has dropped. It opens no session: without a live one there is nothing to follow.
 */
@Inject
class ObserveAccessChanges(private val sessions: ClusterSessions) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(cluster: ClusterId): Flow<Long> = sessions.live
        .map { live -> live.firstOrNull { it.clusterId == cluster } }
        .distinctUntilChanged { old, new -> old === new }
        .flatMapLatest { session -> session?.accessCache?.invalidations ?: emptyFlow() }
}
