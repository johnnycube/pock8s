package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules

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

/** Access reviews against the API server of one cluster. */
interface AccessReviewPort {
    /** One `SelfSubjectRulesReview` for the namespace. */
    suspend fun rules(cluster: ClusterId, namespace: String): AccessRules

    /** One `SelfSubjectAccessReview` for a precise question. */
    suspend fun canI(cluster: ClusterId, namespace: String?, query: AccessQuery): Boolean
}
