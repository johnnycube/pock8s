package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClientConfig
import io.github.johnnycube.kubekmp.client.KubeClients
import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.client.KtorKubeClient
import io.github.johnnycube.kubekmp.core.Sha256Fingerprint
import io.github.johnnycube.kubekmp.transport.ClientIdentity
import io.github.johnnycube.kubekmp.transport.ClusterConnection
import io.github.johnnycube.kubekmp.transport.CredentialSource
import io.github.johnnycube.kubekmp.transport.EngineSpec
import io.github.johnnycube.kubekmp.transport.InsecureTlsApi
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.kubekmp.transport.ServerEndpoint
import io.github.johnnycube.kubekmp.transport.TlsConfig
import io.github.johnnycube.kubekmp.transport.TlsTrust
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots

/** The field manager of the app. Unused while the release is read-only, set so the first write cannot forget it. */
internal const val FIELD_MANAGER: String = "pock8s"

/**
 * Builds connections from the domain's endpoint. Shared by the probe and the sessions, so the TLS decision is made in
 * one place: verified TLS with the cluster's roots and pin, the acknowledged insecure mode only from the domain value
 * that proves the opt-in, and plain http only without credentials (decision 0003).
 */
internal class Connections(
    private val engines: KubeEngines,
    private val config: KubeClientConfig = KubeClientConfig(defaultFieldManager = FIELD_MANAGER),
) {
    fun endpoint(endpoint: Endpoint): ServerEndpoint =
        ServerEndpoint.parse(endpoint.server.url, allowInsecureHttp = endpoint.tls is TlsMode.PlainHttp)

    /** TLS settings for [endpoint]. [pin] overrides the endpoint's own pin, which is how the probe learns the CA. */
    fun tls(endpoint: Endpoint, identity: ClientIdentity? = null, pin: Set<Sha256Fingerprint>? = null): TlsConfig =
        when (val tls = endpoint.tls) {
            is TlsMode.Verified -> {
                val base = when (val roots = tls.roots) {
                    TrustRoots.System -> TlsTrust.SystemRoots
                    is TrustRoots.CustomCa -> TlsTrust.CustomCa(roots.pemBundle)
                }
                val pins = pin ?: tls.pin?.let { setOf(fingerprint(it)) }
                val trust = if (pins.isNullOrEmpty()) base else TlsTrust.Pinned(pins, base)
                TlsConfig(trust, tls.serverName, identity)
            }
            is TlsMode.InsecureSkipVerify -> TlsConfig(insecureTrust(), clientIdentity = identity)
            is TlsMode.PlainHttp -> TlsConfig()
        }

    suspend fun client(
        endpoint: Endpoint,
        credentials: CredentialSource,
        identity: ClientIdentity? = null,
        pin: Set<Sha256Fingerprint>? = null,
    ): KtorKubeClient {
        val server = endpoint(endpoint)
        // An http endpoint never gets credentials: the library refuses anything but NoCredentialSource there.
        val source = if (server.isHttps) credentials else NoCredentialSource
        val connection = ClusterConnection(server, if (server.isHttps) tls(endpoint, identity, pin) else TlsConfig(), source)
        return KubeClients.create(connection, engines, config)
    }

    /** Drops the engine of a throwaway TLS configuration, so probing does not grow the pool. */
    suspend fun evict(endpoint: Endpoint, pin: Set<Sha256Fingerprint>) {
        val spec = EngineSpec(tls(endpoint, pin = pin), config.transport.timeouts, config.transport.limits)
        engines.tls.evict(spec)
    }

    /** Built only here, from [TlsMode.InsecureSkipVerify], which the import review creates after the user opted in. */
    @OptIn(InsecureTlsApi::class)
    private fun insecureTrust(): TlsTrust = TlsTrust.InsecureAcknowledged()

    companion object {
        fun fingerprint(pin: CaFingerprint): Sha256Fingerprint = Sha256Fingerprint.parse(pin.sha256Hex)
    }
}
