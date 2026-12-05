package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.flow.Flow

/** All configured clusters, pinned first, for the cluster list, the cluster picker and the rail. */
@Inject
class ObserveClusters(private val clusters: ClusterRepository) {
    operator fun invoke(): Flow<List<ClusterConfig>> = clusters.observeAll()
}
