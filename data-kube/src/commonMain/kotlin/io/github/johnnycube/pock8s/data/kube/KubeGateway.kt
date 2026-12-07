package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.http.RedirectReceiverFactory
import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import io.github.johnnycube.pock8s.domain.port.LoginBrowser
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * The app's entry into the gateway: the ports `data-kube` implements, over one set of HTTP engines and one OIDC
 * session registry for the whole process. The shell creates one instance in its graph and binds the ports from it,
 * so no type of the client library crosses the module boundary (only this module may know it).
 *
 * The engines pool one engine per TLS configuration and client identity, so every session of a cluster shares
 * connections while no two clusters share trust or a client certificate. [close] closes them at process end.
 */
class KubeGateway internal constructor(
    private val engines: KubeEngines,
    ports: GatewayPorts,
    identities: ClientIdentitySource,
    receivers: RedirectReceiverFactory,
    clock: Clock,
    context: CoroutineContext,
    /** Monotonic time for the permission cache of every session. */
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) {
    private val scope = CoroutineScope(SupervisorJob() + context)
    private val connections = Connections(engines)
    private val oidc = OidcRuntime(
        engines,
        ports.vault,
        ports.identities,
        ports.consent,
        ports.clusters,
        ports.browser,
        receivers,
        clock,
        scope,
        timeSource,
    )

    val sessionFactory: ClusterSessionFactory =
        KubeClusterSessionFactory(connections, ports.vault, identities, oidc.credentials, ports.cache, clock, context, timeSource)

    val connectionProbe: ConnectionProbe = KubeConnectionProbe(connections)

    val kubeconfigReader: KubeconfigReader = KubeKubeconfigReader(context)

    val oidcLogin: OidcLogin = oidc.login

    suspend fun close() {
        scope.cancel()
        engines.close()
    }

    companion object
}

/** The domain ports the gateway uses, implemented by the app's other adapters. */
class GatewayPorts(
    val vault: CredentialVault,
    val identities: IdentityRepository,
    val consent: IdentityConsentStore,
    val clusters: ClusterRepository,
    /** Opens the login page; the app implements it with Custom Tabs. */
    val browser: LoginBrowser,
    /** Discovery and OpenAPI documents across sessions, see [ApiDocumentCache]. */
    val cache: ApiDocumentCache = ApiDocumentCache.None,
)
