package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import kotlinx.coroutines.flow.first

/**
 * Interactive OIDC login for an identity, after a `LoginRequired` failure or for a newly imported identity.
 *
 * The login counts as pending while the browser is open, so the app lock does not lock the vault under it. After a
 * successful login every cluster of the identity is renewed: a live session still holds the old credentials and the
 * failure they caused, and the screens of those clusters open a new one by themselves.
 *
 * On Android 17 a provider on the user's LAN needs the local network permission as a cluster there does. It is checked
 * before the browser opens, and once more when the provider could not be reached, as [explainedBy] does for clusters. The
 * login adapter does the same for the token endpoint, which only it knows and which may be another host.
 */
@Inject
class LoginIdentity(
    private val identities: IdentityRepository,
    private val clusters: ClusterRepository,
    private val vault: CredentialVault,
    private val oidc: OidcLogin,
    private val sessions: ClusterSessions,
    private val pending: PendingLogins,
    private val checkLocalNetwork: CheckLocalNetwork,
) {
    /** [redirect] is the setting of the cluster the login starts from; the login covers every cluster of the identity. */
    suspend operator fun invoke(id: IdentityId, redirect: RedirectStyle): Outcome<Unit> = caught(saving = true) {
        val identity = identities.find(id) ?: return Outcome.Failure(KubeFailure.Unexpected("Unknown identity"))
        // Tokens go straight into the vault, so there is no point in a login the vault cannot store.
        if (vault.state.value == VaultState.Locked) return Outcome.Failure(KubeFailure.VaultLocked)
        val provider = identity.provider
        provider?.let { beyondStorage(StepSentences.LOGIN) { checkLocalNetwork(it) } }?.let { return Outcome.Failure(it) }
        val outcome = beyondStorage(StepSentences.LOGIN) { pending.during { limit -> oidc.login(identity, redirect, limit) } }
        // Its last cluster was removed while the browser was open. The tokens must not outlive it.
        if (outcome is Outcome.Success && identities.find(id) == null) {
            beyondStorage(StepSentences.LOGIN) { oidc.logout(id) }
            return Outcome.Failure(KubeFailure.Unexpected("Unknown identity"))
        }
        if (outcome is Outcome.Success) {
            val signedIn = clusters.observeAll().first().filter { (it.auth as? AuthRef.Oidc)?.identity == id }.map { it.id }
            beyondStorage(StepSentences.RECONNECT_AFTER_LOGIN) { sessions.renew(signedIn, resolved = true) }
        }
        if (outcome is Outcome.Failure && provider != null && outcome.failure.missedTheProvider) {
            beyondStorage(StepSentences.LOGIN) { checkLocalNetwork(provider) }?.let { return Outcome.Failure(it) }
        }
        return outcome
    }

    private val KubeFailure.missedTheProvider: Boolean
        get() = when (this) {
            is KubeFailure.LoginFailed -> stage == LoginStage.PROVIDER || stage == LoginStage.EXCHANGE_UNREACHABLE
            else -> isConnectivity
        }
}
