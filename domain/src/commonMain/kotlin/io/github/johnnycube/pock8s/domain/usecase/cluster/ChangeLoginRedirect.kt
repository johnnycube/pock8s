package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * Chooses where the identity provider returns the browser after a login started from an OIDC cluster: the loopback
 * listener (the default) or the app link (spec, "OIDC session rules", rule 2). It changes only the next login, not the
 * session, the tokens or what the app trusts; each login still checks state, issuer, nonce and PKCE. So no
 * re-authentication, and live sessions stay open. The change goes to the security log, with the styles only, never the
 * address, before it is saved, as the lock timeout's does: a change that cannot be logged does not happen.
 */
@Inject
class ChangeLoginRedirect(
    private val clusters: ClusterRepository,
    private val log: SecurityLog,
    private val clock: Clock,
) {
    suspend operator fun invoke(id: ClusterId, redirect: RedirectStyle): Outcome<Unit> = caught("Saving the redirect") {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        if (config.auth !is AuthRef.Oidc) return Outcome.Failure(KubeFailure.Unexpected("The cluster does not sign in with OIDC"))
        if (config.loginRedirect == redirect) return Outcome.Success(Unit)
        try {
            log.record(
                SecurityEvent(
                    clock.now(),
                    SecurityEventKind.LOGIN_REDIRECT_CHANGED,
                    id,
                    "${config.loginRedirect.name} -> ${redirect.name}",
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return Outcome.Failure(KubeFailure.Unexpected("The change could not be written to the security log"))
        }
        clusters.save(config.copy(loginRedirect = redirect))
        return Outcome.Success(Unit)
    }
}
