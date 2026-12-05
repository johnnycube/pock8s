package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile

// Outbound ports. Adapters implement them. Tests use hand-written fakes, never mocks.

fun interface Clock {
    fun nowEpochSeconds(): Long
}

interface ClusterRepository {
    suspend fun all(): List<ClusterProfile>

    suspend fun find(id: ClusterId): ClusterProfile?

    suspend fun save(profile: ClusterProfile)

    /** Removes the cluster with everything that belongs to it, including its vault entries. */
    suspend fun remove(id: ClusterId)
}
