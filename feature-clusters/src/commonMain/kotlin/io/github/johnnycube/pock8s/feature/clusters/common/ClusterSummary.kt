package io.github.johnnycube.pock8s.feature.clusters.common

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy

/** How a cluster's TLS reads on screen. */
enum class TlsKind { SYSTEM_ROOTS, CUSTOM_CA, SKIP_VERIFY, PLAIN_HTTP }

/** What the cluster screens show about a stored cluster. No secret: the credential is named by kind only. */
@Immutable
data class ClusterSummary(
    val id: ClusterId,
    val name: String,
    val code: String,
    val environment: Environment,
    val writePolicy: WritePolicy,
    val server: String,
    val tls: TlsKind,
    val serverName: String?,
    val pin: CaFingerprint?,
    val auth: AuthKind,
    /** Exec and port-forward go through the write guard like any write; off only after re-authentication. */
    val execCountsAsWrite: Boolean = true,
    /** The demo cluster: it has no server, no login and no Prometheus of its own, and its name is fixed. */
    val demo: Boolean = false,
) {
    val insecure: Boolean get() = tls == TlsKind.SKIP_VERIFY || tls == TlsKind.PLAIN_HTTP

    companion object {
        fun of(config: ClusterConfig): ClusterSummary {
            val tls = config.endpoint.tls
            return ClusterSummary(
                id = config.id,
                name = config.name,
                code = config.profile.code,
                environment = config.profile.environment,
                writePolicy = config.profile.writePolicy,
                server = config.endpoint.server.url,
                tls = when (tls) {
                    is TlsMode.Verified -> if (tls.roots is TrustRoots.CustomCa) TlsKind.CUSTOM_CA else TlsKind.SYSTEM_ROOTS
                    is TlsMode.InsecureSkipVerify -> TlsKind.SKIP_VERIFY
                    is TlsMode.PlainHttp -> TlsKind.PLAIN_HTTP
                },
                serverName = (tls as? TlsMode.Verified)?.serverName,
                pin = config.endpoint.pin,
                auth = AuthKind.of(config.auth),
                execCountsAsWrite = config.profile.execCountsAsWrite,
                demo = config.id.isDemo,
            )
        }
    }
}

enum class AuthKind {
    TOKEN,
    CLIENT_CERTIFICATE,
    OIDC,
    ANONYMOUS,
    UNSUPPORTED,
    ;

    companion object {
        fun of(auth: AuthRef): AuthKind = when (auth) {
            is AuthRef.Token -> TOKEN
            is AuthRef.ClientCertificate -> CLIENT_CERTIFICATE
            is AuthRef.Oidc -> OIDC
            AuthRef.Anonymous -> ANONYMOUS
            is AuthRef.Unsupported -> UNSUPPORTED
        }
    }
}
