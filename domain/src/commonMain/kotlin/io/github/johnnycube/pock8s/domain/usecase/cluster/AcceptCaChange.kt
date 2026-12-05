package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ReauthReason
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.port.UserAuthenticator
import kotlin.time.Clock

/**
 * The user confirms a changed CA after a `CaChanged` failure. Needs re-authentication, re-pins, moves the OIDC consent
 * binding to the new CA (it is the same server the user already trusts) and closes the session so the next connection
 * uses the new pin. Both fingerprints are logged.
 */
@Inject
class AcceptCaChange(
    private val clusters: ClusterRepository,
    private val authenticator: UserAuthenticator,
    private val consent: IdentityConsentStore,
    private val sessions: ClusterSessions,
    private val clock: Clock,
    private val log: SecurityLog,
) {
    suspend operator fun invoke(id: ClusterId, presented: CaFingerprint): Outcome<Unit> {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        if (config.endpoint.tls !is TlsMode.Verified) return Outcome.Failure(KubeFailure.Unexpected("Only verified TLS has a pin"))
        val auth = authenticator.reauthenticate(ReauthReason.ACCEPT_CHANGED_CA)
        if (auth is Outcome.Failure) return auth
        val previous = config.endpoint.pin
        clusters.save(config.copy(endpoint = config.endpoint.withPin(presented)))
        val clusterAuth = config.auth
        if (clusterAuth is AuthRef.Oidc && consent.allowed(clusterAuth.identity).any { it.origin == config.endpoint.origin }) {
            consent.allow(clusterAuth.identity, ServerBinding(config.endpoint.origin, presented))
        }
        sessions.dispose(id)
        log.record(SecurityEvent(clock.now(), SecurityEventKind.CA_CHANGE_ACCEPTED, id, "${previous?.display} -> ${presented.display}"))
        return Outcome.Success(Unit)
    }
}
