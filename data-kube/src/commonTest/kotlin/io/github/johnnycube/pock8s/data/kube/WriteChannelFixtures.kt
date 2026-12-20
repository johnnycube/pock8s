package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannel
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort

/**
 * The write channel's ports of one session of [cluster] over [holder], as a session of the gateway wires them, bound to
 * [guard]. The channel sends only to the server the user confirmed, as the client reports it for each write: a test's
 * fake client must name its cluster's server ([serving]).
 */
internal fun writeChannel(
    cluster: ClusterId,
    holder: ClientHolder,
    guard: ActionGuard,
    discovery: DiscoveryPort = FakeDiscoveryPort(),
    auth: AuthContext = AuthContext.None,
    fingerprints: MaskFingerprints = KubeFixtures.editMasking().fingerprints,
): KubeWriteChannel = KubeWriteChannels.forTests(guard).forCluster(cluster, KubeWriteConnection(holder, auth), discovery, fingerprints)

/** A fake client of [cluster]'s server, as the gateway would open one for it: its writes report that server. */
internal fun serving(cluster: ClusterConfig): FakeKubeClient = FakeKubeClient().apply { server = cluster.endpoint.server.url }
