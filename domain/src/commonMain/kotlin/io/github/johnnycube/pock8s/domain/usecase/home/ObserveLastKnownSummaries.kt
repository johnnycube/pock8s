package io.github.johnnycube.pock8s.domain.usecase.home

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSummaryStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * What Home knew about each cluster the last time it asked, so a cluster that is unreachable now, and every cluster
 * before the first refresh after a start, shows its last numbers with their age instead of nothing.
 */
@Inject
class ObserveLastKnownSummaries(private val store: ClusterSummaryStore, private val clusters: ClusterRepository) {
    operator fun invoke(): Flow<Map<ClusterId, LastKnownSummary>> =
        combine(store.observeAll(), clusters.observeAll()) { known, configs ->
            val ids = configs.map { it.id }.toSet()
            known.filterKeys { it in ids }
        }.distinctUntilChanged()
}
