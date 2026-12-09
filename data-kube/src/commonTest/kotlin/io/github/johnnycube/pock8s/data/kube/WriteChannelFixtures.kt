package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannel
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures

/**
 * The write channel's ports of one session of [cluster] over [holder], as a session of the gateway wires them, bound to
 * [guard]: the ports send to the server of [endpoint], which the tests' clusters share (`Fixtures.endpoint()`).
 */
internal fun writeChannel(
    cluster: ClusterId,
    holder: ClientHolder,
    guard: ActionGuard,
    discovery: DiscoveryPort = FakeDiscoveryPort(),
    endpoint: Endpoint = Fixtures.endpoint(),
    auth: AuthContext = AuthContext.None,
): KubeWriteChannel = KubeWriteChannels.forTests(guard).forCluster(cluster, KubeWriteConnection(holder, endpoint, auth), discovery)
