package io.github.johnnycube.pock8s.feature.clusters.add

import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn

/** Why a homelab opt-in cannot be chosen. The screen shows the option disabled with this reason, never hides it. */
enum class OptInBlock {
    /** Production never skips verification or uses `http://` (decision 0001). */
    PRODUCTION,

    /** Credentials are never sent over `http://` (decision 0001). Only anonymous clusters may use it. */
    CREDENTIALS,

    /** An OIDC login only goes to a server whose certificate authority is verified and pinned. */
    LOGIN,
}

/**
 * The homelab opt-in rules as the screens apply them. The domain enforces the same rules on import ([ClusterRules] and the
 * import review); here they decide what the user may tick, so a choice the import would refuse is never offered.
 */
object HomelabRules {
    fun block(optIn: InsecureOptIn, environment: Environment, sendsCredentials: Boolean, login: Boolean): OptInBlock? = when {
        environment == Environment.PRODUCTION -> OptInBlock.PRODUCTION
        optIn == InsecureOptIn.PLAIN_HTTP && sendsCredentials -> OptInBlock.CREDENTIALS
        optIn == InsecureOptIn.INSECURE_SKIP_VERIFY && login -> OptInBlock.LOGIN
        else -> null
    }

    /** The opt-ins that stay valid after a change of environment or credential. A blocked one is withdrawn, not kept. */
    fun keep(
        optIns: Set<InsecureOptIn>,
        environment: Environment,
        sendsCredentials: Boolean,
        login: Boolean,
    ): Set<InsecureOptIn> = optIns.filterTo(mutableSetOf()) { block(it, environment, sendsCredentials, login) == null }
}
