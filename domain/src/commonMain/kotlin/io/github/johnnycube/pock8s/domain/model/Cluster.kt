package io.github.johnnycube.pock8s.domain.model

import kotlin.jvm.JvmInline

@JvmInline
value class ClusterId(val value: String)

enum class Environment {
    PRODUCTION,
    STAGING,
    DEVELOPMENT,
    LAB,
    ;

    companion object {
        private val production = Regex("^(prod|production|prd|live)\\d*$")
        private val staging = Regex("^(stage|staging|stg|preprod|uat)\\d*$")
        private val development = Regex("^(dev|development|test|sandbox)\\d*$")

        /**
         * Suggests an environment from a kubeconfig context name. It looks at whole name
         * parts only, so `prod-eu` is production and `delivery` or `product-team` is not.
         * The user confirms the suggestion on import.
         */
        fun suggestFor(contextName: String): Environment {
            val parts = contextName.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            return when {
                parts.any { production.matches(it) } -> PRODUCTION
                parts.any { staging.matches(it) } -> STAGING
                parts.any { development.matches(it) } -> DEVELOPMENT
                else -> LAB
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

    companion object {
        fun defaultFor(environment: Environment): WritePolicy =
            if (environment == Environment.PRODUCTION) WRITE_WINDOW else OPEN
    }
}

data class ClusterProfile(
    val id: ClusterId,
    val name: String,
    /** Two to four characters shown in the context dock, for example `PRD`. */
    val code: String,
    val environment: Environment,
    val writePolicy: WritePolicy = WritePolicy.defaultFor(environment),
) {
    init {
        require(code.length in CODE_LENGTH) { "Cluster code needs 2 to 4 characters: $code" }
    }

    val isProduction: Boolean get() = environment == Environment.PRODUCTION

    companion object {
        private val CODE_LENGTH = 2..4

        /** Derives a default code from the cluster name, for example `homelab` gives `HOM`. */
        fun defaultCode(name: String): String {
            val letters = name.filter { it.isLetterOrDigit() }.uppercase()
            return when {
                letters.length >= 3 -> letters.take(3)
                letters.length == 2 -> letters
                else -> (letters + "XX").take(2)
            }
        }
    }
}
