package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.http.AppLinkRedirects
import io.github.johnnycube.kubekmp.auth.http.RedirectReceiverFactory
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ConnectionPool
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import io.github.johnnycube.pock8s.domain.port.LocalNetworkAccess
import io.github.johnnycube.pock8s.domain.port.LoginBrowser
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.port.TokenRefreshes
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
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
 * connections while no two clusters share trust or a client certificate. [connectionPool] closes their connections on
 * lock and keeps the engines usable; [close] closes them at process end.
 */
class KubeGateway internal constructor(
    private val engines: GatewayEngines,
    private val ports: GatewayPorts,
    identities: ClientIdentitySource,
    receivers: RedirectReceiverFactory,
    clock: Clock,
    context: CoroutineContext,
    /**
     * The app's one write channel, from its graph, built with the graph's one guard. Every session's write, exec and
     * port-forward ports are its, so a ticket of any other guard sends nothing.
     */
    private val channels: KubeWriteChannels,
    /**
     * The graph's fingerprint key and nonce source: every session's edit port masks with it, and so does the write
     * channel, so the diff of an edit can compare the masked values the two report.
     */
    private val masking: EditMasking,
    /** The app link redirect of the process. Its callbacks arrive through [receiveLoginRedirect]. */
    appLinks: AppLinkRedirects = AppLinkRedirects(RedirectStyle.APP_LINK_URI, OidcRuntime.LOGIN_TIMEOUT),
    /**
     * Monotonic time for the permission cache of every session and the ages in its lists. It must count the time the device
     * sleeps, or both stand still meanwhile. The default is `System.nanoTime`, which stops in deep sleep on Android and in
     * suspend on Linux, so it is for tests and a machine that stays awake: the Android app hands in elapsed realtime.
     */
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    /**
     * The app's one reveal authority, from its graph (M4-12): every session's Secret value port reads only on its grants,
     * so a grant of any other authority reads nothing. Null, in a test, refuses every grant.
     */
    private val reveals: SecretReveals? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + context)
    private val connections = Connections(engines.engines)
    private val oidc = OidcRuntime(
        engines.engines,
        ports.vault,
        ports.identities,
        ports.consent,
        ports.clusters,
        ports.browser,
        CheckLocalNetwork(ports.localNetwork),
        receivers,
        appLinks,
        clock,
        scope,
        timeSource,
    )

    val sessionFactory: ClusterSessionFactory = KubeClusterSessionFactory(
        connections, ports.vault, identities, oidc.credentials, ports.cache, clock, context, channels, masking, timeSource, reveals,
    )

    val connectionProbe: ConnectionProbe = KubeConnectionProbe(connections)

    /** Whether every session's write, exec and port-forward ports send only tickets of [guard]; for the app's graph test. */
    fun sendsOnlyTicketsOf(guard: ActionGuard): Boolean = channels.sendsOnlyTicketsOf(guard)

    /** Whether every session's edit port, and its write channel's answers, mask with [fingerprints]; for the app's graph test. */
    fun masksWith(fingerprints: MaskFingerprints): Boolean = masking.fingerprints === fingerprints

    /** Whether every session's Secret value port reads only on grants of [reveals]; for the app's graph test. */
    fun revealsOnlyGrantsOf(reveals: SecretReveals): Boolean = this.reveals === reveals

    /** Whether every session's write, exec and port-forward ports are [channels]'; for the app's graph test. */
    fun sendsThrough(channels: KubeWriteChannels): Boolean = this.channels === channels

    /** Whether a login that cannot reach its provider asks [access] for the reason; for the app's graph test. */
    fun explainsLoginsWith(access: LocalNetworkAccess): Boolean = ports.localNetwork === access

    val kubeconfigReader: KubeconfigReader = KubeKubeconfigReader(context)

    val oidcLogin: OidcLogin = oidc.login

    /**
     * The OIDC refreshes of the process, which the app lock (`LockApp`) stops at its start and waits for, bounded, before
     * it locks the vault, so a refresh token the provider rotated meanwhile is stored (backlog M2-8).
     */
    val tokenRefreshes: TokenRefreshes = oidc.refreshes

    /**
     * Hands a URL that opened the app's login link activity to the logins waiting for the app link redirect
     * ([RedirectStyle.APP_LINK_URI]). The URL is untrusted, as any app can send it: one at another address, without a
     * waiting login, or without exactly the one state of a waiting login, however malformed, neither completes nor ends
     * a login, and it never throws. Returns true only when a waiting login took the URL as its answer; only then may the
     * app come to the front, which closes the browser tab the user may still be signing in with.
     */
    fun receiveLoginRedirect(callbackUri: String): Boolean = oidc.receiveAppLink(callbackUri)

    /** Every pooled connection of the process, closed by the app lock (`LockApp`) after the sessions. */
    val connectionPool: ConnectionPool = ConnectionPool { engines.closeAll() }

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
    /** Android 17's gate on the local network, for a refresh or a code exchange that did not reach the identity provider. */
    val localNetwork: LocalNetworkAccess = LocalNetworkAccess.NotRequired,
)
