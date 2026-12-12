package io.github.johnnycube.pock8s.domain.model

// What another app may ask pock8s to open: a cluster named by the address of its Kubernetes API server (spec, "Open from
// another app"). Any app on the phone can send it, so every entry is hostile until RequestedServer.parse has read it.

/**
 * An `https://host[:port]` origin from another app, checked. It is a name or an IP address by an allow-list of
 * characters, never a URL taken apart by a general parser: no user info, no path but one bare `/`, no query, no
 * fragment, no zone id, nothing outside ASCII. [host] is in lower case without a trailing dot, an IPv6 address in its
 * canonical form (RFC 5952) without brackets; [port] is 443 when the entry named none, as kubectl reads a `server`.
 */
class RequestedServer private constructor(val host: String, val port: Int) {
    /** `https://host[:port]`, an IPv6 address in brackets, 443 left out: what the notice shows. */
    val url: String get() = HTTPS + (if (':' in host) "[$host]" else host) + (if (port == HTTPS_PORT) "" else ":$port")

    /**
     * Whether [address] is this origin: https only, the host compared as [parse] reads it (case, one trailing dot, IPv6 by
     * value), a missing port 443. A registered address whose host this check refuses matches nothing. The base path is
     * not compared; [FindClustersByServer][io.github.johnnycube.pock8s.domain.usecase.cluster.FindClustersByServer]
     * sends a match with one to the chooser.
     */
    fun matches(address: ServerAddress): Boolean {
        val origin = address.origin
        if (origin.scheme != ServerScheme.HTTPS || origin.port != port) return false
        return Hosts.normalise(origin.host) == host
    }

    override fun equals(other: Any?): Boolean = other is RequestedServer && other.host == host && other.port == port

    override fun hashCode(): Int = host.hashCode() * 31 + port

    override fun toString(): String = url

    companion object {
        /** The longest entry read, as the contract with the sender says; a longer one is refused before it is parsed. */
        const val MAX_LENGTH: Int = 255

        private const val HTTPS = "https://"
        private const val HTTPS_PORT = 443
        private const val MAX_PORT = 65535
        private const val MAX_PORT_DIGITS = 5

        /** Null for anything but `https://host`, `https://host:port` and either with one trailing `/`. */
        fun parse(text: String): RequestedServer? {
            if (text.length > MAX_LENGTH || text.length <= HTTPS.length) return null
            if (!text.regionMatches(0, HTTPS, 0, HTTPS.length, ignoreCase = true)) return null
            val rest = text.substring(HTTPS.length).removeSuffix("/")
            // Every character of what is left must belong to a host or a port: no '/', '?', '#', '@', '%', space or control.
            if (rest.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it !in "-.:[]" }) return null
            val (hostText, portText) = splitHostPort(rest) ?: return null
            val port = when (portText) {
                null -> HTTPS_PORT
                else -> port(portText) ?: return null
            }
            val host = if (rest.startsWith('[')) Hosts.ipv6(hostText) else Hosts.nameOrIpv4(hostText)
            // As poctos's sender: the phone itself and no address name no cluster another device serves.
            return host?.takeIf(Hosts::isElsewhere)?.let { RequestedServer(it, port) }
        }

        /**
         * A registered server as a request writes one, for the chooser beside the request's own line: the host as [parse]
         * reads it, 443 left out for https, the base path kept so a proxied cluster shows what it is.
         */
        fun display(address: ServerAddress): String {
            val origin = address.origin
            val host = Hosts.normalise(origin.host) ?: origin.host
            val printed = if (':' in host) "[$host]" else host
            val https = origin.scheme == ServerScheme.HTTPS
            val port = if (https && origin.port == HTTPS_PORT) "" else ":${origin.port}"
            return "${origin.scheme.name.lowercase()}://$printed$port${address.basePath}"
        }

        /** `[v6]`, `[v6]:port`, `host` or `host:port`; a bare IPv6 address without brackets is no host. */
        private fun splitHostPort(authority: String): Pair<String, String?>? {
            if (authority.startsWith('[')) {
                val close = authority.indexOf(']')
                if (close < 0) return null
                val tail = authority.substring(close + 1)
                return when {
                    tail.isEmpty() -> authority.substring(1, close) to null
                    tail.startsWith(':') -> authority.substring(1, close) to tail.substring(1)
                    else -> null
                }
            }
            if ('[' in authority || ']' in authority) return null
            val parts = authority.split(':')
            return when (parts.size) {
                1 -> parts[0] to null
                2 -> parts[0] to parts[1]
                else -> null
            }
        }

        /** Decimal digits only, no sign and no leading zero, from 1 to 65535. */
        private fun port(text: String): Int? {
            if (text.length !in 1..MAX_PORT_DIGITS || text.any { it !in '0'..'9' } || text[0] == '0') return null
            return text.toInt().takeIf { it <= MAX_PORT }
        }
    }
}

/**
 * The servers one request names, checked: at most [MAX_SERVERS] entries of the array are read, each of at most
 * [RequestedServer.MAX_LENGTH] characters; a null, a refused entry and a repeated server are skipped. Empty means the
 * caller only opens pock8s.
 */
class OpenClusterRequest private constructor(val servers: List<RequestedServer>) {
    val isEmpty: Boolean get() = servers.isEmpty()

    override fun equals(other: Any?): Boolean = other is OpenClusterRequest && other.servers == servers

    override fun hashCode(): Int = servers.hashCode()

    override fun toString(): String = "OpenClusterRequest(${servers.size} servers)"

    companion object {
        /** The most entries read; the ones past it are dropped unread, as the contract says. */
        const val MAX_SERVERS: Int = 8

        val EMPTY: OpenClusterRequest = OpenClusterRequest(emptyList())

        fun of(entries: List<String?>): OpenClusterRequest =
            OpenClusterRequest(entries.take(MAX_SERVERS).mapNotNull { entry -> entry?.let(RequestedServer::parse) }.distinct())
    }
}

/** What a request finds among the registered clusters. */
sealed interface ClusterOpenMatch {
    /** No valid server was named: pock8s only opens, as from its icon. */
    data object NothingAsked : ClusterOpenMatch

    /** No registered cluster uses any of [servers]. Nothing is opened and nothing is added. */
    data class None(val servers: List<RequestedServer>) : ClusterOpenMatch

    /** Exactly one cluster uses the server, at its origin without a base path: it opens as a tap on Home does. */
    data class One(val cluster: ClusterConfig) : ClusterOpenMatch

    /**
     * The user chooses: several clusters use the server (a read-only and an admin registration of one server), or
     * the one that does has a base path, so the origin alone does not say it is the cluster the caller meant.
     */
    data class Several(val servers: List<RequestedServer>, val clusters: List<ClusterConfig>) : ClusterOpenMatch
}

/** Host rules shared by the request's side and the registered side, so both read a host the same way. */
internal object Hosts {
    private const val LOOPBACK_NET = 127
    private const val V4_IN_V6_HEAD = 5
    private const val V4_MAPPED = 0xffff

    private const val MAX_NAME = 253
    private const val MAX_LABEL = 63
    private const val IPV4_PARTS = 4
    private const val IPV6_GROUPS = 8
    private const val MAX_BYTE = 255
    private const val GROUP_DIGITS = 4

    /** A registered host as the request's side reads it; null when it is none (a zone id, a character outside ASCII). */
    fun normalise(host: String): String? {
        if (host.length > MAX_NAME + 1) return null
        if (host.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it !in "-.:" }) return null
        return if (':' in host) ipv6(host) else nameOrIpv4(host)
    }

    /** A DNS name or an IPv4 address in lower case, one trailing dot removed from a name. */
    fun nameOrIpv4(text: String): String? {
        if (text.isEmpty() || text.length > MAX_NAME + 1 || ':' in text) return null
        val lower = text.lowercase()
        if (ipv4(lower) != null) return lower
        return lower.removeSuffix(".").takeIf(::isName)
    }

    /** The canonical text of an IPv6 address (RFC 5952): lower case, no leading zeros, the longest run of zeros as `::`. */
    fun ipv6(text: String): String? {
        val groups = ipv6Groups(text.lowercase()) ?: return null
        var bestStart = -1
        var bestLength = 1
        var index = 0
        while (index < IPV6_GROUPS) {
            if (groups[index] != 0) {
                index++
                continue
            }
            val start = index
            while (index < IPV6_GROUPS && groups[index] == 0) index++
            if (index - start > bestLength) {
                bestStart = start
                bestLength = index - start
            }
        }
        val hex = groups.map { it.toString(radix = 16) }
        if (bestStart < 0) return hex.joinToString(":")
        val head = hex.subList(0, bestStart).joinToString(":")
        val tail = hex.subList(bestStart + bestLength, IPV6_GROUPS).joinToString(":")
        return "$head::$tail"
    }

    /**
     * Whether a host read by [nameOrIpv4] or [ipv6] can be another device: not a `localhost` name, not 127/8, not 0.0.0.0,
     * not `::` or `::1`, and an IPv4 address within an IPv6 one judged as that IPv4 address. The same rule as poctos's.
     */
    fun isElsewhere(host: String): Boolean {
        if (':' in host) return ipv6Groups(host)?.let(::elsewhere) == true
        ipv4(host)?.let { return elsewhere(it) }
        return host.split('.').last() != "localhost"
    }

    private fun elsewhere(bytesOrGroups: List<Int>): Boolean {
        if (bytesOrGroups.size == IPV4_PARTS) return bytesOrGroups[0] != LOOPBACK_NET && bytesOrGroups.any { it != 0 }
        val mapped = bytesOrGroups[V4_IN_V6_HEAD]
        // ::ffff:a.b.c.d and the old ::a.b.c.d are judged as a.b.c.d; :: and ::1 are the second form of 0.0.0.0 and 0.0.0.1.
        if (bytesOrGroups.take(V4_IN_V6_HEAD).any { it != 0 } || (mapped != 0 && mapped != V4_MAPPED)) return true
        val (high, low) = bytesOrGroups.takeLast(2)
        if (high == 0 && low <= 1) return false
        return elsewhere(listOf(high / 256, high % 256, low / 256, low % 256))
    }

    /** Letters, digits and inner hyphens; not a number at its end, which resolvers read as an IPv4 address. */
    private fun isName(name: String): Boolean {
        val labels = name.split('.')
        val last = labels.last()
        return name.length <= MAX_NAME &&
            labels.all { it.length in 1..MAX_LABEL && !it.startsWith('-') && !it.endsWith('-') && it.none { c -> c == ':' } } &&
            !last.all { it in '0'..'9' } &&
            !(last.startsWith("0x") && last.drop(2).all { it in '0'..'9' || it in 'a'..'f' })
    }

    /** Four decimal numbers without leading zeros, which some readers take for octal. */
    private fun ipv4(text: String): List<Int>? {
        val parts = text.split('.')
        if (parts.size != IPV4_PARTS) return null
        return parts.map { part ->
            if (part.length !in 1..3 || part.any { it !in '0'..'9' } || (part.length > 1 && part[0] == '0')) return null
            part.toInt().takeIf { it <= MAX_BYTE } ?: return null
        }
    }

    /** The eight groups of an IPv6 address; its last two may be written as an IPv4 address. */
    private fun ipv6Groups(text: String): List<Int>? {
        val halves = text.split("::")
        if (halves.size > 2) return null
        val head = groups(halves[0], last = halves.size == 1) ?: return null
        if (halves.size == 1) return head.takeIf { it.size == IPV6_GROUPS }
        val tail = groups(halves[1], last = true) ?: return null
        val zeros = IPV6_GROUPS - head.size - tail.size
        return if (zeros < 1) null else head + List(zeros) { 0 } + tail
    }

    private fun groups(text: String, last: Boolean): List<Int>? {
        if (text.isEmpty()) return emptyList()
        val parts = text.split(':')
        return parts.flatMapIndexed { index, part ->
            if (last && index == parts.lastIndex && '.' in part) {
                val (a, b, c, d) = ipv4(part) ?: return null
                listOf(a * 256 + b, c * 256 + d)
            } else {
                // Hex digits only: toIntOrNull also reads a sign, and "-1" is no group.
                if (part.length !in 1..GROUP_DIGITS || part.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
                listOf(part.toInt(radix = 16))
            }
        }
    }
}
