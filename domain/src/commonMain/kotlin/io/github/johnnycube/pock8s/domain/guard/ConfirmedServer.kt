package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots

/**
 * The server a ticket's write may go to (M4-5): the confirmed cluster's server address, the TLS
 * server name configured for it and the trust its connections use, as the guard read them from its own repository when
 * the user confirmed. The write channel's last-moment check compares the server and TLS server name of every attempt,
 * as kube-kmp reports them in its `OutgoingWrite` (the base URL and the configured `tls-server-name` of the client the
 * attempt goes out on), with the confirmed ones ([admits]), so a lab ticket is not sent on a client built for
 * production, whatever cluster id the gateway paired it with.
 *
 * Servers are compared structurally, never as strings: both sides go through [ServerAddress.parse], which lowercases the
 * host, drops the brackets of an IPv6 host, makes the port explicit (443 for https, 80 for http) and trims the trailing
 * slashes of the base path; a side that does not parse admits nothing. The TLS server name is the configured override
 * (the kubeconfig's `tls-server-name`), lowercased, and null when there is none and always for a cluster whose TLS is not
 * verified. It is not the effective SNI: equal configuration is what is compared.
 *
 * The [trust] is the kind of TLS (verified against the system roots or the kubeconfig's own CA, `insecure-skip-tls-verify`
 * or plain HTTP) and, for the kubeconfig's CA, that CA data ([ConfirmedTrust]). It is part of the value, so an edit of
 * the trust between the confirmation and the send refuses the redemption (`ActionGuard.redeem`), and the write channel
 * compares it with the trust the library reports for every attempt (`OutgoingWrite.trust`, what the engine the attempt
 * goes out on trusts): the kind and the SHA-256 of every certificate of the CA bundle, in order, so a client that
 * verifies the server with another CA, an added certificate or no verification at all sends nothing. The domain holds
 * the PEM, not the digests: it has no PEM parser, and the channel computes the confirmed side from it with kube-kmp's
 * `Spki`. Any disagreement between the two sides, a bundle block the engine's TLS stack reads and `Spki` does not
 * included, or a trust the library cannot name (`UNKNOWN`), refuses the write as `SERVER_CHANGED`. The CA pin is left
 * out: only the trust screen sets it (`PinServerCa`, `AcceptCaChange`), and the transport checks it on every connection.
 *
 * Only the server is bound, not the identity: two registrations of one server pass the same comparison, so every write
 * gets the strictest friction of the registrations of its server (backlog M9-8, [sameServer]).
 */
@ConsistentCopyVisibility
data class ConfirmedServer private constructor(
    /** The parsed server address, or null when the stored one does not parse: then no server is admitted. */
    val address: ServerAddress?,
    val tlsServerName: String?,
    /** The trust the user confirmed the server with, or null when the guard knows no server (it then admits nothing). */
    val trust: ConfirmedTrust?,
) {
    /**
     * Whether an attempt to [server] (a base URL) with the configured TLS server name [tlsServerName] goes here: what
     * kube-kmp's `OutgoingWrite` reports for each attempt of a write.
     */
    fun admits(server: String, tlsServerName: String?): Boolean {
        val confirmed = address ?: return false
        val parsed = (ServerAddress.parse(server) as? ServerAddress.Parsed.Valid)?.address ?: return false
        return parsed == confirmed && tlsServerName?.lowercase() == this.tlsServerName
    }

    /** Whether [other] names the same server, by parsed address; nothing is the same as a server that does not parse. */
    internal fun sameServer(other: ConfirmedServer): Boolean = address != null && address == other.address

    override fun toString(): String = "ConfirmedServer(${address?.url ?: "none"}${tlsServerName?.let {
        ", tls-server-name $it"
    }.orEmpty()})"

    internal companion object {
        /** What a request to [endpoint] is compared with. The address is parsed again, so both sides read alike. */
        fun of(endpoint: Endpoint): ConfirmedServer = ConfirmedServer(
            address = (ServerAddress.parse(endpoint.server.url) as? ServerAddress.Parsed.Valid)?.address,
            tlsServerName = configuredServerName(endpoint.tls),
            trust = trustOf(endpoint.tls),
        )

        /** For a ticket whose cluster the guard does not know (a test's forged ticket): admits nothing. */
        val NOWHERE: ConfirmedServer = ConfirmedServer(null, null, null)

        private fun configuredServerName(tls: TlsMode): String? = (tls as? TlsMode.Verified)?.serverName?.lowercase()

        private fun trustOf(tls: TlsMode): ConfirmedTrust = when (tls) {
            is TlsMode.Verified -> when (val roots = tls.roots) {
                TrustRoots.System -> ConfirmedTrust.SystemRoots
                is TrustRoots.CustomCa -> ConfirmedTrust.CustomCa(roots.pemBundle)
            }
            is TlsMode.InsecureSkipVerify -> ConfirmedTrust.InsecureSkipVerify
            is TlsMode.PlainHttp -> ConfirmedTrust.PlainHttp
        }
    }
}

/** How the connections of a confirmed server verify it, as the guard read it when the user confirmed ([ConfirmedServer]). */
sealed interface ConfirmedTrust {
    /** Verified TLS against the platform's system roots. */
    data object SystemRoots : ConfirmedTrust

    /**
     * Verified TLS against the kubeconfig's own CA bundle, [pemBundle] as stored. Two are equal when their text without
     * whitespace is: a line ending is no other trust. The text is never printed.
     */
    class CustomCa(val pemBundle: String) : ConfirmedTrust {
        private val normalized: String = pemBundle.replace(WHITESPACE, "")

        override fun equals(other: Any?): Boolean = other is CustomCa && other.normalized == normalized

        override fun hashCode(): Int = normalized.hashCode()

        override fun toString(): String = "CustomCa"

        private companion object {
            val WHITESPACE = Regex("""\s+""")
        }
    }

    /** No certificate is verified (`insecure-skip-tls-verify`, which the user opted in to). */
    data object InsecureSkipVerify : ConfirmedTrust

    /** No TLS: an `http` server. */
    data object PlainHttp : ConfirmedTrust
}
