package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.core.Secret
import io.github.johnnycube.kubekmp.transport.ClientIdentity
import io.github.johnnycube.kubekmp.transport.CredentialSource
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.kubekmp.transport.StaticTokenCredentialSource
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.EventPort
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.port.ResourcePort
import io.github.johnnycube.pock8s.domain.port.SchemaPort
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** The mTLS identity of a client certificate entry, in the form the platform's engine expects. */
internal fun interface ClientIdentitySource {
    suspend fun identity(ref: VaultRef): Outcome<ClientIdentity>

    companion object {
        /** For platforms or tests without client certificates. */
        val None: ClientIdentitySource = ClientIdentitySource { Outcome.Failure(KubeFailure.Unexpected("client certificates are not available")) }
    }
}

/**
 * The credential source of an OIDC identity. Until the OIDC adapter exists every request reports "login required" for
 * the identity, which the screens turn into the login prompt; nothing is sent.
 */
internal fun interface OidcCredentials {
    suspend fun source(identity: IdentityId, config: ClusterConfig): Outcome<CredentialSource>

    companion object {
        val Pending: OidcCredentials = OidcCredentials { identity, _ -> Outcome.Failure(KubeFailure.LoginRequired(identity)) }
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
) : ClusterSessionFactory {
    override suspend fun create(config: ClusterConfig): ManagedClusterSession {
        val auth = AuthContext(identity = (config.auth as? AuthRef.Oidc)?.identity, pin = config.endpoint.pin)
        val holder = ClientHolder { open(config) }
        return KubeClusterSession(config.id, holder, cache, clock, auth, CoroutineScope(SupervisorJob() + context))
    }

    private suspend fun open(config: ClusterConfig): KubeClient {
        val auth = config.auth
        if (auth.sendsCredentials && config.endpoint.tls is io.github.johnnycube.pock8s.domain.model.TlsMode.PlainHttp) {
            throw KubeFailureException(KubeFailure.Unexpected("Credentials are never sent over http"))
        }
        return when (auth) {
            is AuthRef.Token -> connections.client(config.endpoint, StaticTokenCredentialSource(Secret(token(auth.vault))))
            is AuthRef.ClientCertificate -> connections.client(config.endpoint, NoCredentialSource, identity = required(identities.identity(auth.vault)))
            is AuthRef.Oidc -> connections.client(config.endpoint, required(oidc.source(auth.identity, config)))
            AuthRef.Anonymous -> connections.client(config.endpoint, NoCredentialSource)
            is AuthRef.Unsupported -> throw KubeFailureException(KubeFailure.CredentialUnsupported(auth.reason))
        }
    }

    private suspend fun token(ref: VaultRef): String {
        val secret = required(vault.get(ref))
        val token = (secret as? VaultSecret.BearerToken)?.token ?: throw KubeFailureException(KubeFailure.Unexpected("the vault entry is not a token"))
        return token.reveal()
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
) : ManagedClusterSession {
    override val discovery: DiscoveryPort = KubeDiscoveryPort(holder, cache, clusterId, auth, scope)
    override val resources: ResourcePort = KubeResourcePort(holder, discovery, clock, auth, scope)
    override val events: EventPort = KubeEventPort(holder, clock, auth, scope)
    override val access: AccessReviewPort = KubeAccessReviewPort(holder, auth, AccessIdentity("session:${clusterId.value}"))
    override val schema: SchemaPort = KubeSchemaPort(holder, cache, clusterId, auth)

    override fun close() {
        scope.cancel()
        holder.close()
    }
}
