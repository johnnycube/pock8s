package io.github.johnnycube.pock8s.domain.model

/** Kubeconfig text from the file picker, a paste or a QR code. Secret, because files embed tokens and keys. */
data class KubeconfigSource(val content: SecretValue)

/**
 * What the reader found in a kubeconfig, before anything is saved or any network call is made. Aligned with the
 * import report of `kube-kmp-config`: per context the server, TLS mode, auth type, issuer host and every unsupported
 * or insecure item. The reader reports facts; the domain decides what blocks an import.
 *
 * Holds the file's secrets as [SecretValue]s so the import can move them into the vault without reading the file
 * again. Keep a preview in memory only: never in saved state, a Bundle or a route.
 */
data class KubeconfigPreview(
    val contexts: List<ContextPreview>,
    val currentContext: String? = null,
    /** Problems of the file as a whole, for example duplicate names. */
    val fileIssues: List<ImportIssue> = emptyList(),
)

data class ContextPreview(
    val contextName: String,
    val clusterName: String,
    val userName: String?,
    /** Raw `server` value, shown even when invalid. */
    val server: String,
    /** Null when [server] is not a valid address; an [ImportIssue.InvalidServerUrl] says why. */
    val serverAddress: ServerAddress?,
    val namespace: String? = null,
    val tls: TlsPreview,
    val auth: AuthPreview,
    val credential: ImportedCredential? = null,
    val issues: List<ImportIssue> = emptyList(),
)

enum class TlsPreviewMode {
    SYSTEM_ROOTS,
    CUSTOM_CA,
    INSECURE_SKIP_VERIFY,
    PLAIN_HTTP,
}

data class TlsPreview(
    val mode: TlsPreviewMode,
    /** `certificate-authority-data`, decoded PEM. Public data, stored with the cluster. */
    val caPem: String? = null,
    val serverName: String? = null,
)

/** The auth type as the review screen names it. No secret values. */
sealed interface AuthPreview {
    data object Token : AuthPreview

    data object ClientCertificate : AuthPreview

    data class Oidc(
        val issuer: String,
        /** Shown prominently: this host receives the user's login. */
        val issuerHost: String,
        val clientId: String,
        val scopes: List<String>,
        /** The file carries tokens (legacy `auth-provider`). They form a separate, unverified identity. */
        val hasEmbeddedTokens: Boolean,
    ) : AuthPreview

    data class Cloud(val provider: CloudProvider) : AuthPreview

    data class UnsupportedExec(val command: String) : AuthPreview

    data class UnsupportedAuthProvider(val name: String) : AuthPreview

    data object BasicAuth : AuthPreview

    data object Anonymous : AuthPreview
}

/** Secret material found in the file, moved into the vault on import and nowhere else. */
sealed interface ImportedCredential {
    data class Token(val token: SecretValue) : ImportedCredential

    data class ClientCertificate(val certificatePem: String, val privateKeyPem: SecretValue) : ImportedCredential

    data class Oidc(val clientSecret: SecretValue?, val refreshToken: SecretValue?, val idToken: SecretValue?) : ImportedCredential
}

enum class IssueSeverity {
    /** The context cannot be imported. */
    BLOCKING,

    /** The context can be imported only with an explicit opt-in on the review screen. */
    NEEDS_OPT_IN,

    /** Shown, does not block. */
    INFO,
}

/** One finding of the import review. Severity is a domain rule, so every reader adapter gets the same treatment. */
sealed interface ImportIssue {
    val severity: IssueSeverity

    /** `token-file`, `client-key`, `certificate-authority` and similar. Never read (decision 0001). */
    data class FileReference(val field: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    data object ProxyUrl : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    data object InsecureSkipVerify : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.NEEDS_OPT_IN
    }

    data object PlainHttp : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.NEEDS_OPT_IN
    }

    /** Skip-verify together with CA data is contradictory; the library rejects it. */
    data object SkipVerifyWithCa : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    data class InvalidServerUrl(val reason: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    data object IssuerNotHttps : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    /** A context points at a cluster or user entry that does not exist. */
    data class MissingEntry(val name: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    data class DuplicateName(val name: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    /** Imported without a credential; it never receives a token until a supported login replaces it. */
    data class AuthUnsupported(val reason: UnsupportedAuth) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.INFO
    }

    /** An `http://` server with a credential. Credentials are never sent over plain http (decision 0001). */
    data object CredentialsOverPlainHttp : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    /** Skip-verify with an OIDC login, which only goes to a server whose certificate authority is verified and pinned. */
    data object LoginNeedsVerifiedTls : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    /**
     * The app has this login with its issuer written as [stored]: another case of the host, a port or a slash at the end. The
     * provider accepts only one of the two, and the clusters that use the stored login must not lose theirs to an import.
     */
    data class LoginIssuerDiffers(val stored: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    data object EmbeddedOidcTokens : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.INFO
    }

    /** `certificate-authority-data` is not a PEM certificate. Verification against it is impossible. */
    data object InvalidCaData : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    /** `tls-server-name` is not a host name, so it cannot stand in for the URL host during verification. */
    data object InvalidTlsServerName : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    /**
     * The user entry is recognised but broken, for example a client certificate without its key. [reason] is a fixed
     * text from the reader, never file content. Blocking, so a broken credential is never imported as anonymous access.
     */
    data class InvalidCredential(val reason: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.BLOCKING
    }

    /**
     * The server address is a loopback or unspecified address (`127.0.0.1`, `localhost`, `::1`, `0.0.0.0` as k3d and
     * kind write it). It works on the computer the file came from, never from the phone, which would connect to
     * itself. Shown so the user can change the address after import instead of wondering why the cluster is unreachable.
     */
    data class LoopbackServer(val host: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.INFO
    }

    /** `as`, `as-groups` and the like are ignored: requests run as the user itself, which may have more rights. */
    data object ImpersonationIgnored : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.INFO
    }

    /** The context's default namespace is not a valid name and was dropped. */
    data object NamespaceDropped : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.INFO
    }

    /** A cloud plugin setting failed validation and was dropped. [field] names the setting, never its value. */
    data class CloudParameterDropped(val field: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.INFO
    }

    /** A file-level note: an entry without name, server or cluster reference was skipped. [location] like `clusters[2]`. */
    data class SkippedEntry(val location: String) : ImportIssue {
        override val severity: IssueSeverity get() = IssueSeverity.INFO
    }
}

enum class InsecureOptIn { INSECURE_SKIP_VERIFY, PLAIN_HTTP }

/**
 * An existing identity, or another context of the same file, with the same issuer, client and scopes: this context will use
 * that login. Its server needs consent, now or before the login first goes there, and the screen names who uses the login.
 */
data class IdentityReuse(
    val identity: IdentityId?,
    val sharedWithContexts: List<String>,
    /** Names of the stored clusters that use the identity. [sharedWithContexts] counts only for those that are added too. */
    val clustersUsingIdentity: List<String>,
)

/** One context as the review screen shows it, with the domain's suggestions and verdict. */
data class ImportCandidate(
    val context: ContextPreview,
    val suggestedName: String,
    val suggestedCode: String,
    /** Colour and label only. The write policy is always [WritePolicy.IMPORT_DEFAULT]. */
    val suggestedEnvironment: Environment,
    val blockers: List<ImportIssue>,
    val requiredOptIns: Set<InsecureOptIn>,
    val identityReuse: IdentityReuse? = null,
) {
    val importable: Boolean get() = blockers.isEmpty()
}

data class ImportReview(val candidates: List<ImportCandidate>, val fileIssues: List<ImportIssue>) {
    val importable: Boolean get() = fileIssues.none { it.severity == IssueSeverity.BLOCKING }
}

/** What the user chose for one context on the review screen. */
data class ImportDecision(
    val contextName: String,
    val name: String,
    val code: String,
    val environment: Environment,
    val optIns: Set<InsecureOptIn> = emptySet(),
    /**
     * Consent to send the login this context shares with other clusters to its server too. Without it the cluster uses that
     * login all the same, and the user is asked before it first goes to this server.
     */
    val shareIdentity: Boolean = false,
)

sealed interface ImportRejection {
    data class Blocked(val issues: List<ImportIssue>) : ImportRejection

    data class OptInMissing(val optIns: Set<InsecureOptIn>) : ImportRejection

    data class Invalid(val violations: List<ClusterViolation>) : ImportRejection

    data object UnknownContext : ImportRejection

    /** Clusters with the same issuer, client and scopes use one login, and the one the app has has another client secret or none. */
    data object ClientSecretDiffers : ImportRejection

    /** The login the app has lost its client secret, and this context brings none, so the cluster could never log in. */
    data object ClientSecretLost : ImportRejection

    /** As [ImportIssue.LoginIssuerDiffers], for a login that an earlier context of the same import made. */
    data class IssuerDiffers(val stored: String) : ImportRejection

    /** Writing to the vault or the database failed. Nothing of this context was kept. */
    data class Failed(val failure: KubeFailure) : ImportRejection
}

data class ImportResult(val imported: List<ClusterId>, val rejected: Map<String, ImportRejection>)
