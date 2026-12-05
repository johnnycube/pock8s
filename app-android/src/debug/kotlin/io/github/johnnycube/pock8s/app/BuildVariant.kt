package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.app.lock.LockState
import io.github.johnnycube.pock8s.app.platform.PendingClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What the debug build adds to the graph: the [DemoClusters], until `data-kube` exists. Remove this file and its
 * release twin when it lands, and bind the gateway's factory in `AppGraph`.
 */
internal object BuildVariant {
    fun clusterSessionFactory(): ClusterSessionFactory = DemoClusterSessionFactory(fallback = PendingClusterSessionFactory)

    /** After the first unlock of the process, never before: the demo goes through the real lock like everything else. */
    fun onCreate(application: Pock8sApplication) {
        val graph = application.graph
        MainScope().launch {
            graph.appLock.state.first { it == LockState.Unlocked }
            DemoClusters.seedIfEmpty(graph.clusterRepository, graph.navigationStateStore)
        }
    }
}
