package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import kotlin.time.Instant

/**
 * The row of the demo cluster, a made-up cluster that answers from memory. Its id is
 * [io.github.johnnycube.pock8s.domain.model.ClusterId.DEMO], and it needs no credential.
 */
fun interface DemoCluster {
    fun addedAt(now: Instant): ClusterConfig
}
