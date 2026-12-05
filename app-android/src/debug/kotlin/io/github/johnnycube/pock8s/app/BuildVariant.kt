package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.app.lock.LockState
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What the debug build adds to the graph: the [DemoClusters], served in front of the gateway's session factory so the
 * UI can be explored without a cluster. Every other cluster goes to the gateway.
 */
internal object BuildVariant {
    fun clusterSessionFactory(gateway: ClusterSessionFactory): ClusterSessionFactory = DemoClusterSessionFactory(fallback = gateway)

    /** After the first unlock of the process, never before: the demo goes through the real lock like everything else. */
    fun onCreate(application: Pock8sApplication) {
        val graph = application.graph
        MainScope().launch {
            graph.appLock.state.first { it == LockState.Unlocked }
            DemoClusters.seedIfEmpty(graph.clusterRepository, graph.navigationStateStore)
        }
    }
}
