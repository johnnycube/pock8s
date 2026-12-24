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

    /**
     * A login was waiting for the browser when the app's process ended (Android closed it in the background), so its
     * result never arrived. Said once, when this cluster's login screen is next opened, and only without an active
     * session; with one, the screen shows the session and says it under it ([ClusterLoginState.lostUnderSession]).
     */
    data object Lost : IdentityStatus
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
    /** A login was waiting when the app's last process ended; see [IdentityStatus.Lost]. */
    val lost: Boolean = false,
    /** The system dialog or the app's settings are open for the local network permission. */
    val networkBusy: Boolean = false,
) {
    /**
     * The identity provider is on the LAN and Android has not allowed the app there (Android 17). Not a failed login: the
     * browser never opened or its result could not be exchanged, and the screen offers the permission instead.
     */
    val localNetwork: KubeFailure.LocalNetworkDenied? get() = lastFailure as? KubeFailure.LocalNetworkDenied

    val status: IdentityStatus?
        get() {
            val session = identity?.session ?: return null
            if (interrupted) return IdentityStatus.Interrupted
            if (lost && session !is IdentitySession.Active) return IdentityStatus.Lost
            return when (session) {
                is IdentitySession.Active -> IdentityStatus.LoggedIn(session.account, session.expiresAt)
                IdentitySession.LoggedOut, IdentitySession.LoginRequired ->
                    lastFailure.takeIf { localNetwork == null }?.let(IdentityStatus::Rejected) ?: IdentityStatus.LoginRequired
            }
        }

    /**
     * The last login failed while an older session stayed active: the screen shows the session and, under it, that the new
     * login failed and why. Nothing is hidden silently, also when the old session keeps working.
     */
    val reloginFailure: KubeFailure?
        get() = lastFailure.takeIf { !interrupted && localNetwork == null && identity?.session is IdentitySession.Active }

    /**
     * A login was lost with the process while a session is active: the older one, or a login that finished just before
     * the process ended and left the flag behind. The session is shown, the lost login under it.
     */
    val lostUnderSession: Boolean get() = lost && !interrupted && identity?.session is IdentitySession.Active

    /** Consent comes first: before any token goes to this server, the user allows it for this identity. */
    val needsConsent: Boolean get() = identity?.serverAllowed == false
}

sealed interface ClusterLoginIntent {
    data object Login : ClusterLoginIntent

    /** Asks for the local network permission the identity provider needs, then starts the login. */
    data object GrantLocalNetwork : ClusterLoginIntent

    data object CancelLogin : ClusterLoginIntent

    /** Puts this server on the identity's allow-list, bound to the pinned CA. */
    data object AllowServer : ClusterLoginIntent

    /** Leaves the server off the list: the cluster stays blocked. */
    data object DenyServer : ClusterLoginIntent

    data object Back : ClusterLoginIntent
}
