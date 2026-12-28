package io.github.johnnycube.pock8s.domain.model

import kotlin.jvm.JvmInline
import kotlin.time.Instant

@JvmInline
value class ClusterId(val value: String) {
    /** The demo cluster, by this id alone: a cluster of the same name or server under another id is a real one. */
    val isDemo: Boolean get() = this == DEMO

    companion object {
        /** The fixed id of the demo cluster, whose answers are made up in the app. Every other id is random. */
        val DEMO: ClusterId = ClusterId("demo-cluster")
    }
}

enum class Environment {
    PRODUCTION,
    STAGING,
    DEVELOPMENT,
    LAB,
    ;

    /**
     * Higher means more protection. Moving to a lower value is "lowering" the environment, which needs
     * re-authentication and is logged (decision 0001).
     */
    val strictness: Int
        get() = when (this) {
            PRODUCTION -> 3
            STAGING -> 2
            DEVELOPMENT -> 1
            LAB -> 0
        }

    companion object {
        private val production = Regex("^(prod|production|prd|live)\\d*$")
        private val staging = Regex("^(stage|staging|stg|preprod|uat)\\d*$")
        private val development = Regex("^(dev|development|test|sandbox)\\d*$")

        /**
         * Suggests an environment from a kubeconfig context name for the import review screen. It looks at whole
         * name parts only, so `prod-eu` is production and `staging-west` is staging. A name it does not recognise, like
         * `delivery` or `homelab`, is production: every cluster counts as production until the user says otherwise.
         *
         * It is a suggestion for the colour and label only. The write policy never follows from it: a heuristic that
         * misses a production cluster must not leave it writable, so every import starts with
         * [WritePolicy.IMPORT_DEFAULT].
         */
        fun suggestFor(contextName: String): Environment {
            val parts = contextName.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            return when {
                parts.any { production.matches(it) } -> PRODUCTION
                parts.any { staging.matches(it) } -> STAGING
                parts.any { development.matches(it) } -> DEVELOPMENT
                else -> PRODUCTION
            }
        }
    }
}

/** How writes are gated on a cluster. */
enum class WritePolicy {
    /** Writes are possible at any time. Friction still scales with risk. */
    OPEN,

    /** The cluster is read-only until the user opens a timed write window with biometrics. */
    WRITE_WINDOW,
    ;

    val strictness: Int get() = if (this == WRITE_WINDOW) 1 else 0

    companion object {
        /**
         * Every imported cluster starts here, whatever its name (decision 0001, replacing the name heuristic that
         * failed open). Opening it up later is a lowering and needs re-authentication.
         */
        val IMPORT_DEFAULT: WritePolicy = WRITE_WINDOW
    }
}

/**
 * The part of a cluster that guard rails and the context dock need.
 *
 * Plain data without checks in the constructor: rows loaded from the database must never crash the app. Rules are
 * checked by [ClusterRules] where values are created or changed.
 */
data class ClusterProfile(
    val id: ClusterId,
    val name: String,
    /** Two to four characters shown in the context dock, for example `PRD`. */
    val code: String,
    val environment: Environment,
    val writePolicy: WritePolicy,
    /**
     * Exec and port-forward count as writes: they need the write window and a confirmation like any other write (spec,
     * "Production guard rails"). True unless the user turned it off for this cluster, which lowers protection and so
     * needs re-authentication. The default is the safe side, so a row or a caller that does not say is protected. It is
     * the user's stored choice; what the guard applies is [execIsAWrite].
     */
    val execCountsAsWrite: Boolean = true,
) {
    val isProduction: Boolean get() = environment == Environment.PRODUCTION

    /**
     * Whether exec and port-forward are writes here. Always on production, whatever [execCountsAsWrite] says: there a
     * shell needs the write window and the typed confirmation. The stored choice is kept, so it applies again when the
     * cluster's environment changes back.
     */
    val execIsAWrite: Boolean get() = execCountsAsWrite || isProduction

    companion object {
        private val CODE = Regex("^[A-Z0-9]{2,4}$")

        fun isValidCode(code: String): Boolean = CODE.matches(code)

        /** Derives a default code from the cluster name, for example `homelab` gives `HOM`. */
        fun defaultCode(name: String): String {
            val letters = name.filter { it.isLetterOrDigit() && it.code < ASCII_LIMIT }.uppercase()
            return when {
                letters.length >= 3 -> letters.take(3)
                letters.length == 2 -> letters
                else -> (letters + "XX").take(2)
            }
        }

        private const val ASCII_LIMIT = 128
    }
}

/**
 * A configured cluster: everything stored in the database about it. Credentials are referenced, never contained.
 */
data class ClusterConfig(
    val profile: ClusterProfile,
    val endpoint: Endpoint,
    val auth: AuthRef,
    /** Namespace of the kubeconfig context. The namespace picker falls back to it when listing namespaces is forbidden. */
    val defaultNamespace: String? = null,
    /** Context name in the imported file, kept to recognise a re-import of the same context. */
    val sourceContext: String? = null,
    val addedAt: Instant,
    /** Pinned clusters sort first and refresh on Home. */
    val pinned: Boolean = false,
    /** The redirect of an OIDC login started from this cluster. Only OIDC clusters use it; the app link is opt-in. */
    val loginRedirect: RedirectStyle = RedirectStyle.LOOPBACK,
) {
    val id: ClusterId get() = profile.id
    val name: String get() = profile.name

    /** Drives the permanent warning badge next to the cluster code. */
    val insecure: Boolean get() = endpoint.tls.isInsecure
}

/** A rule a cluster configuration breaks. The import review and settings screens show one message per value. */
enum class ClusterViolation {
    BLANK_NAME,
    DUPLICATE_NAME,
    INVALID_CODE,
    INVALID_DEFAULT_NAMESPACE,

    /** The name and the code of the demo cluster ([ClusterRules.DEMO_NAME]). */
    NAME_OF_THE_DEMO,
    CODE_OF_THE_DEMO,

    /** Production never allows `insecure-skip-tls-verify` or `http://` (decision 0001, also a SQL CHECK). */
    PRODUCTION_INSECURE_TLS,

    /** Credentials are never sent over `http://`. Only anonymous access may use it. */
    CREDENTIALS_OVER_PLAIN_HTTP,

    /**
     * An OIDC login goes only to a server whose certificate authority is verified and pinned. Without that the login would be
     * refused at every connection, so such a cluster is not added.
     */
    LOGIN_NEEDS_VERIFIED_TLS,

    /** The TLS mode does not fit the scheme, for example verified TLS on an `http://` URL. */
    SCHEME_MISMATCH,
}

/** Invariants of a cluster configuration. Checked by every use case that creates or changes one. */
object ClusterRules {
    /**
     * The name and the code of the demo cluster, which no other cluster gets, also while the demo is not there. The question before a
     * write shows only these two, so a real cluster must not look like the demo there. What the demo is, its id decides alone.
     */
    const val DEMO_NAME: String = "demo"
    const val DEMO_CODE: String = "DEMO"

    /** Why a cluster other than the demo cannot be called [name] with [code]; null when it can. */
    fun takenByTheDemo(name: String, code: String): KubeFailure? =
        ofTheDemo(name, code).takeIf { it.isNotEmpty() }?.let { KubeFailure.PolicyViolation(it) }

    /** What of [name] and [code] belongs to the demo, the name first. */
    fun ofTheDemo(name: String, code: String): List<ClusterViolation> = listOfNotNull(
        ClusterViolation.NAME_OF_THE_DEMO.takeIf { isDemoName(name) },
        ClusterViolation.CODE_OF_THE_DEMO.takeIf { isDemoCode(code) },
    )

    /** The two halves of [ofTheDemo], for a form that says at each field what is wrong with it. */
    fun isDemoName(name: String): Boolean = name.trim().equals(DEMO_NAME, ignoreCase = true)

    fun isDemoCode(code: String): Boolean = code.trim() == DEMO_CODE

    fun violations(config: ClusterConfig): List<ClusterViolation> = buildList {
        val profile = config.profile
        if (profile.name.isBlank()) add(ClusterViolation.BLANK_NAME)
        if (!ClusterProfile.isValidCode(profile.code)) add(ClusterViolation.INVALID_CODE)
        val namespace = config.defaultNamespace
        if (namespace != null && !Names.isDns1123Label(namespace)) add(ClusterViolation.INVALID_DEFAULT_NAMESPACE)
        val tls = config.endpoint.tls
        if (profile.isProduction && tls.isInsecure) add(ClusterViolation.PRODUCTION_INSECURE_TLS)
        val http = config.endpoint.server.origin.scheme == ServerScheme.HTTP
        if (http != (tls is TlsMode.PlainHttp)) add(ClusterViolation.SCHEME_MISMATCH)
        if (http && config.auth.sendsCredentials) add(ClusterViolation.CREDENTIALS_OVER_PLAIN_HTTP)
        if (tls is TlsMode.InsecureSkipVerify && config.auth is AuthRef.Oidc) add(ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS)
    }
}
