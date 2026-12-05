package io.github.johnnycube.pock8s.app.platform

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession

/**
 * Stand-ins for the two `data-kube` ports that `DefaultClusterSessions` needs, so the graph can bind `ClusterSessions`
 * (and with it `LockApp`) before the gateway adapter exists. Both refuse: no connection is ever made through them.
 * Replace the bindings in `AppGraph` when `data-kube` lands.
 */
object PendingConnectionProbe : ConnectionProbe {
    override suspend fun probe(endpoint: Endpoint): Outcome<ProbeResult> =
        Outcome.Failure(KubeFailure.Unreachable("cluster connections arrive with the gateway adapter"))
}

object PendingClusterSessionFactory : ClusterSessionFactory {
    override suspend fun create(config: ClusterConfig): ManagedClusterSession =
        throw UnsupportedOperationException("cluster sessions arrive with the gateway adapter")
}
