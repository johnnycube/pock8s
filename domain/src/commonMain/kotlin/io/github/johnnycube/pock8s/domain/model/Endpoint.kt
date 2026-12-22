package io.github.johnnycube.pock8s.domain.model

import kotlin.jvm.JvmInline
import kotlin.time.Instant

enum class ServerScheme { HTTPS, HTTP }

/**
 * Scheme, host and port: the unit of trust. OIDC consent, pins and the import review all speak about origins,
 * never about full URLs, because a base path does not change who receives the token.
 */
data class ServerOrigin(val scheme: ServerScheme, val host: String, val port: Int) {
    override fun toString(): String {
        val printedHost = if (':' in host) "[$host]" else host
        return "${scheme.name.lowercase()}://$printedHost:$port"
    }
}

/**
 * A validated API server address. A base path is kept and requests append to it, never resolve against it.
 * Userinfo, query and fragment are rejected, as the library does.
 */
data class ServerAddress(val origin: ServerOrigin, val basePath: String = "") {
    val url: String get() = "$origin$basePath"

    sealed interface Parsed {
        data class Valid(val address: ServerAddress) : Parsed

        data class Invalid(val reason: String) : Parsed
    }

    companion object {
        private const val HTTPS_PORT = 443
        private const val HTTP_PORT = 80
        private const val MAX_PORT = 65535

        /** Parses a kubeconfig `server` value. Shared by the import adapter and the domain so both agree. */
        fun parse(url: String): Parsed {
            val text = url.trim()
            val schemeEnd = text.indexOf("://")
            if (schemeEnd <= 0) return Parsed.Invalid("missing scheme")
            val scheme = when (text.substring(0, schemeEnd).lowercase()) {
                "https" -> ServerScheme.HTTPS
                "http" -> ServerScheme.HTTP
                else -> return Parsed.Invalid("scheme must be https or http")
            }
            val rest = text.substring(schemeEnd + 3)
            if ('?' in rest || '#' in rest) return Parsed.Invalid("query and fragment are not allowed")
            val slash = rest.indexOf('/')
            val authority = if (slash < 0) rest else rest.substring(0, slash)
            val path = if (slash < 0) "" else rest.substring(slash).trimEnd('/')
            if ('@' in authority) return Parsed.Invalid("user info is not allowed")
            if (authority.any { it.isWhitespace() || it.code < SPACE }) return Parsed.Invalid("invalid characters in host")
            val (host, portText) = splitHostPort(authority) ?: return Parsed.Invalid("invalid host")
            if (host.isEmpty()) return Parsed.Invalid("missing host")
            val port = when (portText) {
                null -> if (scheme == ServerScheme.HTTPS) HTTPS_PORT else HTTP_PORT
                else -> portText.toIntOrNull()?.takeIf { it in 1..MAX_PORT } ?: return Parsed.Invalid("invalid port")
            }
            if (path.contains("/../") || path.endsWith("/..") || path.contains("/./")) return Parsed.Invalid("dot segments in path")
            return Parsed.Valid(ServerAddress(ServerOrigin(scheme, host.lowercase(), port), path))
        }

        private fun splitHostPort(authority: String): Pair<String, String?>? {
            if (authority.startsWith("[")) {
                val close = authority.indexOf(']')
                if (close < 0) return null
                val host = authority.substring(1, close)
                val tail = authority.substring(close + 1)
                return when {
                    tail.isEmpty() -> host to null
                    tail.startsWith(":") -> host to tail.substring(1)
                    else -> null
                }
            }
            val colon = authority.lastIndexOf(':')
            if (colon < 0) return authority to null
            if (authority.indexOf(':') != colon) return null
            return authority.substring(0, colon) to authority.substring(colon + 1)
        }

        private const val SPACE = 32
    }
}

/** SHA-256 of a CA certificate's SubjectPublicKeyInfo, lower-case hex without separators. */
@JvmInline
value class CaFingerprint(val sha256Hex: String) {
    /** Groups of four for display, so users can compare fingerprints by eye. */
    val display: String get() = sha256Hex.chunked(DISPLAY_GROUP).joinToString(" ")

    companion object {
        private const val DISPLAY_GROUP = 4
        private const val HEX_LENGTH = 64
        private val HEX = Regex("^[0-9a-f]{64}$")

        /** Accepts `AB:CD:...` and plain hex in any case. Returns null for anything that is not 32 bytes of hex. */
        fun parse(text: String): CaFingerprint? {
            val normalised = text.filterNot { it == ':' || it.isWhitespace() }.lowercase()
            return if (normalised.length == HEX_LENGTH && HEX.matches(normalised)) CaFingerprint(normalised) else null
        }
    }
}

/** Where certificate verification starts. User-installed CAs are never trusted (decision 0001). */
sealed interface TrustRoots {
    /** The platform's system CAs. */
    data object System : TrustRoots

    /** The kubeconfig's CA bundle. It replaces the system roots for this cluster only. */
    data class CustomCa(val pemBundle: String) : TrustRoots
}

/**
 * How the connection to a cluster is secured. The two insecure modes exist only for homelab clusters, need an
 * explicit opt-in per cluster on the import review screen, carry a permanent badge and are never allowed on
 * production ([ClusterRules]). Neither is ever created from a kubeconfig alone: [acknowledgedAt] records the opt-in.
 */
sealed interface TlsMode {
    val isInsecure: Boolean

    data class Verified(
        val roots: TrustRoots,
        /** `tls-server-name`: used for verification and SNI, never by disabling hostname checks. */
        val serverName: String? = null,
        /** CA pin. Null until the user pins it on the trust screen or typed it at import; nothing connects before. */
        val pin: CaFingerprint? = null,
    ) : TlsMode {
        override val isInsecure: Boolean get() = false
    }

    /** `insecure-skip-tls-verify`, opted in by the user. */
    data class InsecureSkipVerify(val acknowledgedAt: Instant) : TlsMode {
        override val isInsecure: Boolean get() = true
    }

    /** An `http://` server, opted in by the user. Never carries credentials. */
    data class PlainHttp(val acknowledgedAt: Instant) : TlsMode {
        override val isInsecure: Boolean get() = true
    }
}

data class Endpoint(val server: ServerAddress, val tls: TlsMode) {
    val origin: ServerOrigin get() = server.origin

    /** The pinned CA, if any. Only verified TLS can be pinned. */
    val pin: CaFingerprint? get() = (tls as? TlsMode.Verified)?.pin

    fun withPin(pin: CaFingerprint?): Endpoint = when (tls) {
        is TlsMode.Verified -> copy(tls = tls.copy(pin = pin))
        else -> this
    }
}
