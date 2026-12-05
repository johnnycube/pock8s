package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.app.platform.PendingClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory

/**
 * What the release build adds to the graph: nothing beyond the refusing stand-in for `data-kube`. No demo clusters and
 * no fakes; `domain-testing` is not on this classpath, and build-logic fails any release configuration that reaches it.
 * The debug build's counterpart in `src/debug` has the same members.
 */
internal object BuildVariant {
    fun clusterSessionFactory(): ClusterSessionFactory = PendingClusterSessionFactory

    fun onCreate(application: Pock8sApplication) = Unit
}
