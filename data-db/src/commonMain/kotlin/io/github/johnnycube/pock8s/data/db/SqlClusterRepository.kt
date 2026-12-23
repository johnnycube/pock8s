package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.CloudProvider
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * [ClusterRepository] on the `cluster` table. Saving is an upsert that updates the row in place, so a cluster's
 * navigation state, preferences and caches survive every save; removal cascades into all of them.
 *
 * A save that breaks a domain invariant the schema backs (production with insecure TLS, credentials over http, an
 * insecure mode without opt-in) fails with the driver's constraint exception: no code path can store such a cluster.
 */
class SqlClusterRepository(
    database: Pock8sDatabase,
    private val context: CoroutineContext,
) : ClusterRepository {
    private val queries = database.clusterQueries

    override fun observeAll(): Flow<List<ClusterConfig>> =
        queries.selectAll().asFlow().mapToList(context).map { rows -> rows.map(ClusterRows::config) }

    override suspend fun find(id: ClusterId): ClusterConfig? = withContext(context) {
        queries.selectById(id.value).executeAsOneOrNull()?.let(ClusterRows::config)
    }

    override suspend fun save(config: ClusterConfig): Unit = withContext(context) {
        ClusterRows.upsert(queries, config)
    }

    override suspend fun remove(id: ClusterId): Unit = withContext(context) {
        queries.deleteById(id.value)
    }

    override suspend fun namedIdentities(): Set<IdentityId> = withContext(context) {
        queries.selectNamedIdentities().executeAsList().map(::IdentityId).toSet()
    }

    override suspend fun clustersNaming(identity: IdentityId): Set<ClusterId> = withContext(context) {
        queries.selectByIdentity(identity.value).executeAsList().map(::ClusterId).toSet()
    }
}

/** Mapping between [ClusterConfig] and its row. */
internal object ClusterRows {
    fun upsert(queries: ClusterQueries, config: ClusterConfig) {
        val profile = config.profile
        val origin = config.endpoint.origin
        val tls = tlsColumns(config.endpoint.tls)
        val auth = authColumns(config.auth)
        queries.upsert(
            id = profile.id.value,
            name = profile.name,
            code = profile.code,
            environment = profile.environment.name,
            write_policy = profile.writePolicy.name,
            server_scheme = origin.scheme.name,
            server_host = origin.host,
            server_port = origin.port.toLong(),
            server_base_path = config.endpoint.server.basePath,
            tls_mode = tls.mode,
            ca_pem = tls.caPem,
            tls_server_name = tls.serverName,
            pinned_ca_sha256 = tls.pin,
            insecure_acknowledged_at = tls.acknowledgedAt,
            auth_type = auth.type,
            vault_ref = auth.vaultRef,
            identity_id = auth.identity,
            unsupported_kind = auth.unsupportedKind,
            unsupported_detail = auth.unsupportedDetail,
            default_namespace = config.defaultNamespace,
            source_context = config.sourceContext,
            added_at = Codecs.nanos(config.addedAt),
            pinned = Codecs.bool(config.pinned),
            login_redirect = config.loginRedirect.name,
            exec_counts_as_write = Codecs.bool(profile.execCountsAsWrite),
        )
    }

    fun config(row: Cluster): ClusterConfig = ClusterConfig(
        profile = ClusterProfile(
            id = ClusterId(row.id),
            name = row.name,
            code = row.code,
            // An unknown value reads as the strictest one, so a damaged row never loosens a guard rail.
            environment = Codecs.enumOr(row.environment, Environment.PRODUCTION),
            writePolicy = Codecs.enumOr(row.write_policy, WritePolicy.WRITE_WINDOW),
            // Any value but 0 reads as the safe side.
            execCountsAsWrite = row.exec_counts_as_write != 0L,
        ),
        endpoint = Endpoint(
            server = ServerAddress(
                origin = ServerOrigin(Codecs.enumOr(row.server_scheme, ServerScheme.HTTPS), row.server_host, row.server_port.toInt()),
                basePath = row.server_base_path,
            ),
            tls = tls(row),
        ),
        auth = auth(row),
        defaultNamespace = row.default_namespace,
        sourceContext = row.source_context,
        addedAt = Codecs.instant(row.added_at),
        pinned = Codecs.bool(row.pinned),
        // An unknown value reads as the default, which works with every registration made for kubelogin.
        loginRedirect = Codecs.enumOr(row.login_redirect, RedirectStyle.LOOPBACK),
    )

    private class TlsColumns(val mode: String, val caPem: String?, val serverName: String?, val pin: String?, val acknowledgedAt: Long?)

    private fun tlsColumns(tls: TlsMode): TlsColumns = when (tls) {
        is TlsMode.Verified -> TlsColumns(
            mode = "VERIFIED",
            caPem = (tls.roots as? TrustRoots.CustomCa)?.pemBundle,
            serverName = tls.serverName,
            pin = tls.pin?.sha256Hex,
            acknowledgedAt = null,
        )
        is TlsMode.InsecureSkipVerify -> TlsColumns("INSECURE_SKIP_VERIFY", null, null, null, Codecs.nanos(tls.acknowledgedAt))
        is TlsMode.PlainHttp -> TlsColumns("PLAIN_HTTP", null, null, null, Codecs.nanos(tls.acknowledgedAt))
    }

    private fun tls(row: Cluster): TlsMode {
        val acknowledged = row.insecure_acknowledged_at?.let(Codecs::instant)
        return when {
            row.tls_mode == "INSECURE_SKIP_VERIFY" && acknowledged != null -> TlsMode.InsecureSkipVerify(acknowledged)
            row.tls_mode == "PLAIN_HTTP" && acknowledged != null -> TlsMode.PlainHttp(acknowledged)
            // Anything else reads as verified TLS: never weaker than what was stored.
            else -> TlsMode.Verified(
                roots = row.ca_pem?.let(TrustRoots::CustomCa) ?: TrustRoots.System,
                serverName = row.tls_server_name,
                pin = row.pinned_ca_sha256?.let(CaFingerprint::parse),
            )
        }
    }

    private class AuthColumns(
        val type: String,
        val vaultRef: String? = null,
        val identity: String? = null,
        val unsupportedKind: String? = null,
        val unsupportedDetail: String? = null,
    )

    private fun authColumns(auth: AuthRef): AuthColumns = when (auth) {
        is AuthRef.Token -> AuthColumns("TOKEN", vaultRef = auth.vault.value)
        is AuthRef.ClientCertificate -> AuthColumns("CLIENT_CERTIFICATE", vaultRef = auth.vault.value)
        is AuthRef.Oidc -> AuthColumns("OIDC", identity = auth.identity.value)
        AuthRef.Anonymous -> AuthColumns("ANONYMOUS")
        is AuthRef.Unsupported -> when (val reason = auth.reason) {
            is UnsupportedAuth.CloudLogin -> unsupported("CLOUD_LOGIN", reason.provider.name)
            is UnsupportedAuth.ExecPlugin -> unsupported("EXEC_PLUGIN", reason.command)
            is UnsupportedAuth.AuthProvider -> unsupported("AUTH_PROVIDER", reason.name)
            UnsupportedAuth.BasicAuth -> unsupported("BASIC_AUTH", null)
        }
    }

    private fun unsupported(kind: String, detail: String?) = AuthColumns("UNSUPPORTED", unsupportedKind = kind, unsupportedDetail = detail)

    private fun auth(row: Cluster): AuthRef {
        val vault = row.vault_ref?.let(::VaultRef)
        val identity = row.identity_id?.let(::IdentityId)
        val detail = row.unsupported_detail.orEmpty()
        return when {
            row.auth_type == "TOKEN" && vault != null -> AuthRef.Token(vault)
            row.auth_type == "CLIENT_CERTIFICATE" && vault != null -> AuthRef.ClientCertificate(vault)
            row.auth_type == "OIDC" && identity != null -> AuthRef.Oidc(identity)
            row.auth_type == "ANONYMOUS" -> AuthRef.Anonymous
            row.unsupported_kind == "CLOUD_LOGIN" -> CloudProvider.entries.firstOrNull { it.name == detail }
                ?.let { AuthRef.Unsupported(UnsupportedAuth.CloudLogin(it)) }
                ?: AuthRef.Unsupported(UnsupportedAuth.AuthProvider(detail))
            row.unsupported_kind == "EXEC_PLUGIN" -> AuthRef.Unsupported(UnsupportedAuth.ExecPlugin(detail))
            row.unsupported_kind == "BASIC_AUTH" -> AuthRef.Unsupported(UnsupportedAuth.BasicAuth)
            // A row this version cannot read never sends a credential.
            else -> AuthRef.Unsupported(UnsupportedAuth.AuthProvider(detail.ifEmpty { row.auth_type }))
        }
    }
}
