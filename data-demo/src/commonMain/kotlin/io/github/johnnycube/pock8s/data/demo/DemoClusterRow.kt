package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ClusterRules
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.DemoCluster
import kotlin.time.Instant

/**
 * The demo cluster's row: a production cluster with the write window, so the demo shows the app at its most careful. Its server is
 * under `.invalid`, which never resolves (RFC 6761), and it has no credential. The trust is the strictest there is, so nothing about
 * it is announced as weak; the pin is a constant that belongs to no CA.
 */
class DemoClusterRow : DemoCluster {
    override fun addedAt(now: Instant): ClusterConfig = ClusterConfig(
        profile = ClusterProfile(
            ClusterId.DEMO,
            ClusterRules.DEMO_NAME,
            ClusterRules.DEMO_CODE,
            Environment.PRODUCTION,
            WritePolicy.WRITE_WINDOW,
        ),
        endpoint = Endpoint(
            ServerAddress(ServerOrigin(ServerScheme.HTTPS, "demo.pock8s.invalid", API_PORT)),
            TlsMode.Verified(TrustRoots.System, pin = NO_CA),
        ),
        auth = AuthRef.Anonymous,
        defaultNamespace = DemoWorld.SHOP,
        addedAt = now,
    )

    private companion object {
        const val API_PORT = 6443

        /** No SHA-256 of anything: 64 hex digits that repeat one byte. */
        val NO_CA = CaFingerprint("de".repeat(32))
    }
}
