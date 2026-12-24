package io.github.johnnycube.pock8s.domain.model

import kotlin.jvm.JvmInline
import kotlin.time.Instant

@JvmInline
value class IdentityId(val value: String)

/**
 * Key of one vault entry. Refs are derived from the owner, so removing a cluster or identity can delete its entries
 * without a lookup table, and the vault can bind the owner into the AEAD associated data.
 */
@JvmInline
value class VaultRef(val value: String) {
    enum class Purpose { TOKEN, CLIENT_CERTIFICATE, OIDC_TOKENS, CLIENT_SECRET }

    /** Whether this is an entry [forCluster] or [forIdentity] names: the only ones `ClusterStore` may take for left behind. */
    val hasOwner: Boolean
        get() = (value.startsWith(CLUSTER) || value.startsWith(IDENTITY)) && Purpose.entries.any { value.endsWith(suffix(it)) }

    companion object {
        private const val CLUSTER = "cluster/"
        private const val IDENTITY = "identity/"

        private fun suffix(purpose: Purpose) = "/${purpose.name.lowercase()}"

        fun forCluster(id: ClusterId, purpose: Purpose): VaultRef = VaultRef(CLUSTER + id.value + suffix(purpose))

        fun forIdentity(id: IdentityId, purpose: Purpose): VaultRef = VaultRef(IDENTITY + id.value + suffix(purpose))

        /** Every entry the cluster may have. */
        fun allOf(id: ClusterId): List<VaultRef> = Purpose.entries.map { forCluster(id, it) }

        /** Every entry the identity may have. */
        fun allOf(id: IdentityId): List<VaultRef> = Purpose.entries.map { forIdentity(id, it) }
    }
}

enum class CloudProvider { EKS, GKE, AKS }

/** Why a kubeconfig user cannot be used yet. Such clusters are imported but never receive a token. */
sealed interface UnsupportedAuth {
    /** Cloud logins arrive in M8. The kubeconfig never chooses a cloud audience (decision 0001). */
    data class CloudLogin(val provider: CloudProvider) : UnsupportedAuth

    /** An exec plugin that cannot run on a phone. Only the command's file name is kept; arguments may hold secrets. */
    data class ExecPlugin(val command: String) : UnsupportedAuth

    data class AuthProvider(val name: String) : UnsupportedAuth

    /** Basic auth was removed from Kubernetes. */
    data object BasicAuth : UnsupportedAuth
}

/** How a cluster authenticates. Points into the vault or at an identity; holds no secret itself. */
sealed interface AuthRef {
    /** True when requests carry a credential. Such clusters never use `http://`. */
    val sendsCredentials: Boolean

    /** Vault entries owned by the cluster itself. Identity entries belong to the identity. */
    val vaultRefs: Set<VaultRef>

    data class Token(val vault: VaultRef) : AuthRef {
        override val sendsCredentials: Boolean get() = true
        override val vaultRefs: Set<VaultRef> get() = setOf(vault)
    }

    /** The private key lives as a non-exportable Keystore key; the vault entry holds the certificate and the key alias. */
    data class ClientCertificate(val vault: VaultRef) : AuthRef {
        override val sendsCredentials: Boolean get() = true
        override val vaultRefs: Set<VaultRef> get() = setOf(vault)
    }

    data class Oidc(val identity: IdentityId) : AuthRef {
        override val sendsCredentials: Boolean get() = true
        override val vaultRefs: Set<VaultRef> get() = emptySet()
    }

    data object Anonymous : AuthRef {
        override val sendsCredentials: Boolean get() = false
        override val vaultRefs: Set<VaultRef> get() = emptySet()
    }

    data class Unsupported(val reason: UnsupportedAuth) : AuthRef {
        override val sendsCredentials: Boolean get() = false
        override val vaultRefs: Set<VaultRef> get() = emptySet()
    }
}

/**
 * Where the identity provider sends the browser back after an OIDC login. A setting of the cluster the login starts
 * from (owner decision of 7 December 2026): [LOOPBACK] by default, because client registrations made for kubelogin
 * allow it; [APP_LINK] only where the user turned it on, because the provider must allow [APP_LINK_URI] as well.
 */
enum class RedirectStyle {
    /** `http://localhost:8000`, or `:18000` when 8000 is taken, as kubelogin uses. */
    LOOPBACK,

    /** [APP_LINK_URI], which Android hands to the app once it verified that the domain names the app. */
    APP_LINK,
    ;

    companion object {
        /** The app link redirect URI. The site publishes the `assetlinks.json` that lets Android verify it. */
        const val APP_LINK_URI: String = "https://pock8s.johanneskueber.com/oidc/callback"
    }
}

/** Where an identity came from. It decides whether its session may be shared. */
enum class IdentityOrigin {
    /** Settings typed or imported without tokens; the session comes from a login in this app. */
    LOGIN,

    /**
     * Tokens found in an imported file (legacy `auth-provider: oidc`). They never overwrite another identity's
     * session and are never shared with other servers (decision 0001).
     */
    IMPORTED_TOKENS,
}

/**
 * What makes two logins the same login: issuer, client and scopes, written the one way the provider reads them. The host's
 * case, a port that is the default, a slash at the end, the order of the scopes and an `openid` left out change nothing. It
 * draws the line where kube-kmp draws it for its sessions (`SameSettingsLoginsTest` compares them).
 *
 * The provider itself accepts only one way of writing the issuer: discovery and every ID token must name it byte for byte.
 * So two logins with equal settings and another [OidcIdentity.issuer] text cannot both work, and none takes the other's
 * place unasked: the import refuses the second one, and `ClusterStore.sameLogins` keeps the one that has logged in.
 */
data class LoginSettings private constructor(val issuer: String, val clientId: String, val scopes: Set<String>) {
    companion object {
        fun of(issuer: String, clientId: String, scopes: Collection<String>): LoginSettings {
            val address = (ServerAddress.parse(issuer) as? ServerAddress.Parsed.Valid)?.address
            return LoginSettings(address?.url ?: issuer.trimEnd('/'), clientId, scopes.toSet() + OPENID)
        }

        private const val OPENID = "openid"
    }
}

/** OIDC settings without tokens. Tokens and the client secret live in the vault under refs of this identity. */
data class OidcIdentity(
    val id: IdentityId,
    /** Validated https issuer URL. */
    val issuer: String,
    val clientId: String,
    val scopes: List<String>,
    val origin: IdentityOrigin = IdentityOrigin.LOGIN,
    val hasClientSecret: Boolean = false,
) {
    /** Clusters with the same settings use one login, and each of their servers needs the user's consent. */
    val settings: LoginSettings get() = LoginSettings.of(issuer, clientId, scopes)

    /** Where the provider is, for the check of the local network; null for an issuer that is no valid address. */
    val provider: ServerOrigin? get() = (ServerAddress.parse(issuer) as? ServerAddress.Parsed.Valid)?.address?.origin
}

/**
 * One entry of an identity's server allow-list. [caFingerprint] is null until the server's CA is pinned; once set,
 * a server with another CA is a different server and needs consent again.
 */
data class ServerBinding(val origin: ServerOrigin, val caFingerprint: CaFingerprint? = null) {
    fun covers(endpoint: Endpoint): Boolean {
        if (origin != endpoint.origin) return false
        val pin = endpoint.pin
        return caFingerprint == null || pin == null || caFingerprint == pin
    }

    companion object {
        fun of(endpoint: Endpoint): ServerBinding = ServerBinding(endpoint.origin, endpoint.pin)
    }
}

/**
 * A secret value: token, key, password, client secret, kubeconfig text.
 *
 * Its `toString` is redacted so a secret never reaches a log line or crash report by accident, and equality runs in
 * constant time. Never put one into saved state, a Bundle or a route.
 */
class SecretValue(private val value: String) {
    /** The plain value. Call it only where the value leaves the process or enters the vault. */
    fun reveal(): String = value

    val isEmpty: Boolean get() = value.isEmpty()

    override fun toString(): String = "SecretValue(***)"

    override fun equals(other: Any?): Boolean {
        if (other !is SecretValue) return false
        val a = value
        val b = other.value
        var diff = a.length xor b.length
        for (i in 0 until maxOf(a.length, b.length)) {
            val ca = if (i < a.length) a[i].code else 0
            val cb = if (i < b.length) b[i].code else 0
            diff = diff or (ca xor cb)
        }
        return diff == 0
    }

    override fun hashCode(): Int = 0
}

/** What the vault stores. The vault adapter decides where each part lives, for example a key in the Keystore. */
sealed interface VaultSecret {
    data class BearerToken(val token: SecretValue) : VaultSecret

    data class ClientCertificate(val certificatePem: String, val privateKeyPem: SecretValue) : VaultSecret

    /**
     * The tokens of one identity. A login stores every field, so a restart resumes the session exactly: [expiresAt]
     * and [obtainedAt] decide when to refresh, and [needsReauthentication] stops refresh attempts the provider has
     * already answered without an ID token. Tokens imported from a kubeconfig have only the two tokens; the
     * adapter then reads the expiry from the ID token.
     */
    data class OidcTokens(
        val refreshToken: SecretValue?,
        val idToken: SecretValue?,
        val accessToken: SecretValue? = null,
        val expiresAt: Instant? = null,
        val obtainedAt: Instant? = null,
        val needsReauthentication: Boolean = false,
        /** Who logged in, for display: the email, else the preferred user name, else the subject. Not a secret. */
        val account: String? = null,
    ) : VaultSecret

    data class ClientSecret(val value: SecretValue) : VaultSecret
}
