package io.github.johnnycube.pock8s.feature.clusters.login

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterIdentity
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import kotlin.time.Instant

/** The identity's state in three words, never by colour alone. */
sealed interface IdentityStatus {
    data class LoggedIn(val account: String?, val expiresAt: Instant?) : IdentityStatus

    data object LoginRequired : IdentityStatus

    /** The last login came back refused by the identity provider or the vault, not cancelled by the user. */
    data class Rejected(val failure: KubeFailure) : IdentityStatus

    /** The app locked while the browser was open (screen off, device lock), so the tokens could not be stored. */
    data object Interrupted : IdentityStatus
}

sealed interface LoginPhase {
    data object Idle : LoginPhase

    /** The authorization URL is open in the browser; the app waits for the redirect to its loopback listener. */
    data object Waiting : LoginPhase
}

@Immutable
data class ClusterLoginState(
    val cluster: ClusterSummary? = null,
    /** Null for clusters without OIDC, and until loaded. */
    val identity: ClusterIdentity? = null,
    val loaded: Boolean = false,
    val phase: LoginPhase = LoginPhase.Idle,
    val lastFailure: KubeFailure? = null,
    val consentBusy: Boolean = false,
    /** The last login was cut off by the app lock. Shown even over an older active session, whose tokens it did not renew. */
    val interrupted: Boolean = false,
) {
    val status: IdentityStatus?
        get() {
            val session = identity?.session ?: return null
            if (interrupted) return IdentityStatus.Interrupted
            lastFailure?.let { return IdentityStatus.Rejected(it) }
            return when (session) {
                is IdentitySession.Active -> IdentityStatus.LoggedIn(session.account, session.expiresAt)
                IdentitySession.LoggedOut, IdentitySession.LoginRequired -> IdentityStatus.LoginRequired
            }
        }

    /** Consent comes first: before any token goes to this server, the user allows it for this identity. */
    val needsConsent: Boolean get() = identity?.serverAllowed == false
}

sealed interface ClusterLoginIntent {
    data object Login : ClusterLoginIntent

    data object CancelLogin : ClusterLoginIntent

    /** Puts this server on the identity's allow-list, bound to the pinned CA. */
    data object AllowServer : ClusterLoginIntent

    /** Leaves the server off the list: the cluster stays blocked. */
    data object DenyServer : ClusterLoginIntent

    data object Back : ClusterLoginIntent
}
