package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.core.Secret
import io.github.johnnycube.kubekmp.transport.ClientIdentity
import io.github.johnnycube.kubekmp.transport.CredentialSource
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.kubekmp.transport.StaticTokenCredentialSource
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannel
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.EditPort
import io.github.johnnycube.pock8s.domain.port.EventPort
import io.github.johnnycube.pock8s.domain.port.ExecPort
import io.github.johnnycube.pock8s.domain.port.HelmStoragePort
import io.github.johnnycube.pock8s.domain.port.LogPort
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.port.ManifestPort
import io.github.johnnycube.pock8s.domain.port.MetricsPort
import io.github.johnnycube.pock8s.domain.port.NameIndexPort
import io.github.johnnycube.pock8s.domain.port.PortForwardPort
import io.github.johnnycube.pock8s.domain.port.PrometheusPort
import io.github.johnnycube.pock8s.domain.port.ResourcePort
import io.github.johnnycube.pock8s.domain.port.SchemaPort
import io.github.johnnycube.pock8s.domain.port.SecretValuePort
import io.github.johnnycube.pock8s.domain.port.SummaryPort
import io.github.johnnycube.pock8s.domain.port.WritePort
import io.github.johnnycube.pock8s.domain.rbac.AccessCache
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * The mTLS identity of a client certificate entry, in the form the platform's engine expects. [failure] says why its key
 * does not sign now, or null when it does; it never blocks its caller's thread.
 */
internal class ClientKey(val identity: ClientIdentity, val failure: suspend () -> KubeFailure? = { null })

internal fun interface ClientIdentitySource {
    suspend fun identity(ref: VaultRef): Outcome<ClientKey>

    companion object {
        /** For platforms or tests without client certificates. */
        val None: ClientIdentitySource =
            ClientIdentitySource { Outcome.Failure(KubeFailure.Unexpected("client certificates are not available")) }
    }
}

/**
 * The credential source of a cluster that authenticates as an OIDC identity ([OidcRuntime] in the app). [failures]
 * receives the reason whenever the source gives no token, so the request fails with the precise [KubeFailure].
 */
internal fun interface OidcCredentials {
    suspend fun source(identity: IdentityId, config: ClusterConfig, failures: CredentialFailures): Outcome<CredentialSource>

    companion object {
        /** Every request reports "login required": for tests and platforms without a login. */
        val Unavailable: OidcCredentials = OidcCredentials { identity, _, _ -> Outcome.Failure(KubeFailure.LoginRequired(identity)) }
    }
}

/**
 * Creates one session per admitted cluster (the domain's gate has run): one client on the process-wide engines, with
 * the cluster's TLS settings and its credential.
 *
 * - token: [StaticTokenCredentialSource]; a 401 is final, there is nothing to refresh,
 * - client certificate: no request credential, the Keystore-backed identity in the TLS settings,
 * - OIDC: the identity's credential source ([OidcCredentials]),
 * - anonymous and plain http: [NoCredentialSource]; an http cluster never has a credential (decision 0003).
 *
 * Credentials are read when the first request needs them, not here, so a vault failure becomes a typed state on the
 * screen that asked (see [ClientHolder]).
 */
internal class KubeClusterSessionFactory(
    private val connections: Connections,
    private val vault: CredentialVault,
    private val identities: ClientIdentitySource,
    private val oidc: OidcCredentials,
    private val cache: ApiDocumentCache,
    private val clock: Clock,
    private val context: CoroutineContext,
    /** The app's one write channel, which every session's write, exec and port-forward ports come from. */
    private val channels: KubeWriteChannels,
    /** The process's fingerprint key and nonce source, which every session's edit port masks with. */
    private val masking: EditMasking,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    /** The app's one reveal authority: every session's [SecretValuePort] reads values only on its grants (M4-12). */
    private val reveals: SecretReveals? = null,
) : ClusterSessionFactory {
    override suspend fun create(config: ClusterConfig): ManagedClusterSession {
        val failures = CredentialFailures()
        val keys = OpenedClientKey()
        val holder = ClientHolder { open(config, failures, keys) }
        val auth = AuthContext(
            identity = (config.auth as? AuthRef.Oidc)?.identity,
            pin = config.endpoint.pin,
            credentialFailure = { failures.last },
            clientKeyFailure = if (config.auth is AuthRef.ClientCertificate) ({ keys.key?.failure?.invoke() }) else null,
            sessionClosed = { holder.closed.value },
        )
        val scope = CoroutineScope(SupervisorJob() + context)
        return KubeClusterSession(
            config.id, holder, cache, clock, auth, scope, channels, timeSource, masking = masking, reveals = reveals,
            endpoint = config.endpoint,
        )
    }

    /** The client key the session's client was opened with, for the failures of its handshakes. */
    private class OpenedClientKey {
        @Volatile
        var key: ClientKey? = null
    }

    private suspend fun open(config: ClusterConfig, failures: CredentialFailures, keys: OpenedClientKey): KubeClient {
        val auth = config.auth
        if (auth.sendsCredentials && config.endpoint.tls is io.github.johnnycube.pock8s.domain.model.TlsMode.PlainHttp) {
            throw KubeFailureException(KubeFailure.Unexpected("Credentials are never sent over http"))
        }
        return when (auth) {
            is AuthRef.Token -> connections.client(config.endpoint, StaticTokenCredentialSource(Secret(token(auth.vault))))
            is AuthRef.ClientCertificate -> {
                val key = stored(identities.identity(auth.vault)).also { keys.key = it }
                connections.client(config.endpoint, NoCredentialSource, identity = key.identity)
            }
            is AuthRef.Oidc -> connections.client(config.endpoint, required(oidc.source(auth.identity, config, failures)))
            AuthRef.Anonymous -> connections.client(config.endpoint, NoCredentialSource)
            is AuthRef.Unsupported -> throw KubeFailureException(KubeFailure.CredentialUnsupported(auth.reason))
        }
    }

    private suspend fun token(ref: VaultRef): String {
        val secret = stored(vault.get(ref))
        val token = (secret as? VaultSecret.BearerToken)?.token
            ?: throw KubeFailureException(KubeFailure.Unexpected("the vault entry is not a token"))
        return token.reveal()
    }

    /** [required] of the vault's own answer: an entry it does not have is the cluster's missing credential, no missing object. */
    private fun <T> stored(outcome: Outcome<T>): T {
        if (outcome.failureOrNull() is KubeFailure.NotFound) throw KubeFailureException(KubeFailure.CredentialMissing)
        return required(outcome)
    }

    private fun <T> required(outcome: Outcome<T>): T = when (outcome) {
        is Outcome.Success -> outcome.value
        is Outcome.Failure -> throw KubeFailureException(outcome.failure)
    }
}

/**
 * One live session: the cluster ports over one client. [close] cancels every watch of the session, closes the client
 * and drops the credential with it; only `ClusterSessions` calls it.
 */
internal class KubeClusterSession(
    override val clusterId: ClusterId,
    private val holder: ClientHolder,
    cache: ApiDocumentCache,
    clock: Clock,
    auth: AuthContext,
    private val scope: CoroutineScope,
    /** The app's one write channel: [writes], [exec] and [portForward] are its ports for this session. */
    channels: KubeWriteChannels,
    /** Monotonic time for the lifetime of cached permissions; it must keep counting while the device sleeps. */
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    /** Where OpenAPI documents are parsed and edits read and written, off the thread that asked. */
    parsing: CoroutineContext = Dispatchers.Default,
    /**
     * The process's fingerprint key and nonce source for the edit port; the write channel masks the answers of an update
     * or an apply with the same key.
     */
    masking: EditMasking,
    /**
     * The app's one reveal authority and the server this session's client was built for: [secretValues] reads a value only
     * on a grant of that authority for this cluster and server. Null refuses every grant.
     */
    reveals: SecretReveals? = null,
    endpoint: Endpoint? = null,
) : ManagedClusterSession {
    override val discovery: DiscoveryPort = KubeDiscoveryPort(holder, cache, clusterId, auth, scope, timeSource)
    private val resourcePort = KubeResourcePort(holder, discovery, clock, auth, scope, timeSource = timeSource)
    override val resources: ResourcePort = resourcePort
    override val events: EventPort = KubeEventPort(holder, clock, auth, scope)
    override val access: AccessReviewPort = KubeAccessReviewPort(holder, auth, AccessIdentity("session:${clusterId.value}"))
    override val accessCache: AccessCache = AccessCache(access, timeSource)
    private val schemas = KubeSchemaPort(holder, discovery, cache, clusterId, auth, timeSource, parsing)
    override val schema: SchemaPort = schemas
    override val logs: LogPort = KubeLogPort(holder, auth)
    override val summary: SummaryPort = KubeSummaryPort(holder, auth)
    override val names: NameIndexPort = KubeNameIndexPort(holder, auth) { resourcePort.cachedRows() }
    override val helm: HelmStoragePort = KubeHelmStoragePort(holder, auth)
    override val metrics: MetricsPort = KubeMetricsPort(holder, auth)
    override val prometheus: PrometheusPort = KubePrometheusPort(holder, auth)
    private val editPort = KubeEditPort(holder, discovery, schemas, masking, auth, parsing)
    override val edits: EditPort = editPort
    override val manifests: ManifestPort = KubeManifestPort(discovery, editPort, masking, parsing, timeSource)
    override val secretValues: SecretValuePort =
        KubeSecretValuePort(clusterId, holder, discovery, masking.fingerprints, auth, reveals, endpoint)
    private val channel: KubeWriteChannel = channels.forCluster(
        clusterId,
        KubeWriteConnection(holder, auth),
        discovery,
        masking.fingerprints,
    )
    override val writes: WritePort = channel.writes
    override val exec: ExecPort = channel.exec
    override val portForward: PortForwardPort = channel.portForward

    override fun close() {
        scope.cancel()
        holder.close()
    }
}
