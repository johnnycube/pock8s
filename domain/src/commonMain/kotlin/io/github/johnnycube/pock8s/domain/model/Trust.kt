package io.github.johnnycube.pock8s.domain.model

/**
 * A cluster typed in by hand on the add-cluster screen. It passes the same rules as an imported context (import review,
 * [ClusterRules], vault), so the manual path cannot create what the import would refuse.
 */
data class ClusterDraft(
    val name: String,
    val code: String,
    val environment: Environment,
    /** As typed. Parsed with [ServerAddress.parse]; an invalid value blocks. */
    val server: String,
    val tls: DraftTls = DraftTls.Verified(),
    val namespace: String? = null,
    val credential: DraftCredential = DraftCredential.None,
)

/** TLS of a hand-typed cluster. The two insecure choices are the per-cluster homelab opt-in (decision 0001). */
sealed interface DraftTls {
    /**
     * [caPem] replaces the system roots for this cluster only. [pin] is a CA SPKI fingerprint the user got out of band;
     * it is pinned at once instead of on the trust screen.
     */
    data class Verified(val caPem: String? = null, val serverName: String? = null, val pin: CaFingerprint? = null) : DraftTls

    data object InsecureSkipVerify : DraftTls

    data object PlainHttp : DraftTls
}

/** The credential of a hand-typed cluster. Secret parts are [SecretValue]s and go to the vault only. */
sealed interface DraftCredential {
    data object None : DraftCredential

    data class Token(val token: SecretValue) : DraftCredential

    data class ClientCertificate(val certificatePem: String, val privateKeyPem: SecretValue) : DraftCredential

    data class Oidc(
        val issuer: String,
        val clientId: String,
        val scopes: List<String>,
        val clientSecret: SecretValue? = null,
    ) : DraftCredential
}

/** What a probe of a stored cluster means for its pin. */
enum class TrustVerdict {
    /** No pin yet: the user compares the fingerprint and confirms it once (trust on first use). */
    FIRST_USE,

    /** The server presents the pinned CA. */
    MATCHES_PIN,

    /** The server presents another CA than the pinned one. The cluster stays blocked until the user confirms. */
    CA_CHANGED,

    /** `insecure-skip-tls-verify` or `http://`: there is no verified CA to pin. */
    NOT_PINNABLE,
}

/**
 * The server-trust screen's facts about a cluster, from an unauthenticated probe. Nothing secret was sent to get them.
 */
data class ServerCheck(
    val origin: ServerOrigin,
    val presented: CaFingerprint?,
    val pinned: CaFingerprint?,
    val serverVersion: String?,
    val verdict: TrustVerdict,
)

/**
 * A cluster's OIDC identity as the login and consent screens show it: who signs in, the state of the login, and whether
 * this cluster's server is on the identity's allow-list.
 */
data class ClusterIdentity(
    val cluster: ClusterId,
    val identity: OidcIdentity,
    val session: IdentitySession,
    val server: ServerOrigin,
    val pin: CaFingerprint?,
    /** True when a [ServerBinding] of the identity covers the cluster's endpoint. */
    val serverAllowed: Boolean,
    /** Other clusters that use the same identity. The consent screen names the number (decision 0001). */
    val otherClusters: Int,
    /** The cluster's [ClusterConfig.loginRedirect]: where a login started here returns. */
    val redirect: RedirectStyle = RedirectStyle.LOOPBACK,
) {
    val issuerHost: String get() = identity.issuer.substringAfter("://").substringBefore('/')
}
