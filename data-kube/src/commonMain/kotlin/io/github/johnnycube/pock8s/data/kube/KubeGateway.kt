package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/**
 * The app's entry into the gateway: the ports `data-kube` implements, over one set of HTTP engines for the whole process.
 * The shell creates one instance in its graph and binds the ports from it, so no type of the client library crosses
 * the module boundary (only this module may know it).
 *
 * The engines pool one engine per TLS configuration and client identity, so every session of a cluster shares
 * connections while no two clusters share trust or a client certificate. [close] closes them at process end.
 */
class KubeGateway internal constructor(
    private val engines: KubeEngines,
    vault: CredentialVault,
    identities: ClientIdentitySource,
    cache: ApiDocumentCache,
    clock: Clock,
    context: CoroutineContext,
    oidc: OidcCredentials = OidcCredentials.Pending,
) {
    private val connections = Connections(engines)

    val sessionFactory: ClusterSessionFactory = KubeClusterSessionFactory(connections, vault, identities, oidc, cache, clock, context)

    val connectionProbe: ConnectionProbe = KubeConnectionProbe(connections)

    val kubeconfigReader: KubeconfigReader = KubeKubeconfigReader(context)

    suspend fun close() {
        engines.close()
    }

    companion object
}
