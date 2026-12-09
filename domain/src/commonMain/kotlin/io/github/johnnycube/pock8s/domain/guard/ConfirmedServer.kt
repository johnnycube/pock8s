package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots

/**
 * The server a ticket's write may go to (M4-5): the confirmed cluster's server address, the TLS
 * server name configured for it and the trust its connections use, as the guard read them from its own repository when
 * the user confirmed. The write channel compares them with what the gateway reports for the client it is about to send
 * with ([admits]), so a lab ticket is not sent on a client the gateway built for production.
 *
 * In step A2 that report is the endpoint the gateway built the client from, not something the client says about
 * itself; step A3 compares the ticket with the library's outgoing write instead.
 *
 * Servers are compared structurally, never as strings: both sides go through [ServerAddress.parse], which lowercases the
 * host, drops the brackets of an IPv6 host, makes the port explicit (443 for https, 80 for http) and trims the trailing
 * slashes of the base path; a side that does not parse admits nothing. The TLS server name is the configured override
 * (the kubeconfig's `tls-server-name`), lowercased, and null when there is none and always for a cluster whose TLS is not
 * verified. It is not the effective SNI: equal configuration is what is compared. The trust is the kind of TLS
 * (verified, `insecure-skip-tls-verify` or plain HTTP) and, for verified TLS with the kubeconfig's CA, that CA data,
 * compared as text without whitespace. So two registrations of one URL with different trust are two servers. The CA pin
 * of trust on first use is left out: the first connection sets it, which may fall between the confirmation and the send.
 *
 * Only the server is bound, not the identity: two registrations of one server with the same trust and different
 * credentials pass the same comparison (backlog M9-8, gives such writes the strictest friction of the server's
 * registrations).
 */
@ConsistentCopyVisibility
data class ConfirmedServer private constructor(
    /** The parsed server address, or null when the stored one does not parse: then no server is admitted. */
    val address: ServerAddress?,
    val tlsServerName: String?,
    /** The kind of TLS and the CA data of verified TLS with a CA of its own; see [trustOf]. */
    private val trust: String?,
) {
    /** Whether a request to [server] (a base URL) over a connection secured as [tls] goes here. */
    fun admits(server: String, tls: TlsMode): Boolean {
        val confirmed = address ?: return false
        val parsed = (ServerAddress.parse(server) as? ServerAddress.Parsed.Valid)?.address ?: return false
        return parsed == confirmed && configuredServerName(tls) == tlsServerName && trustOf(tls) == trust
    }

    override fun toString(): String = "ConfirmedServer(${address?.url ?: "none"}${tlsServerName?.let { ", tls-server-name $it" }.orEmpty()})"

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

        private val WHITESPACE = Regex("""\s+""")

        private fun trustOf(tls: TlsMode): String = when (tls) {
            is TlsMode.Verified -> when (val roots = tls.roots) {
                TrustRoots.System -> "verified, system roots"
                is TrustRoots.CustomCa -> "verified, CA " + roots.pemBundle.replace(WHITESPACE, "")
            }
            is TlsMode.InsecureSkipVerify -> "insecure-skip-tls-verify"
            is TlsMode.PlainHttp -> "plain http"
        }
    }
}
