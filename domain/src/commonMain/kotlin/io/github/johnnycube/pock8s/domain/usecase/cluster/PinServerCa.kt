package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.tryRecord
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/**
 * The first pin of a server, on the trust screen's "First connection": the user compared the fingerprint from
 * [ProbeServer] and pins it. Nothing else pins a first CA (owner decision, 22 December 2026): the session gate refuses
 * a cluster without one. Only a cluster without
 * a pin can be pinned here; replacing a pin is a trust change that needs re-authentication, so a different fingerprint
 * fails with [KubeFailure.CaChanged] and the screen moves to [AcceptCaChange].
 *
 * It binds an OIDC consent for this server that names no CA yet to this one, so a later server with another CA needs
 * consent again. A consent already bound to another CA, by a cluster that shares the login, is left as it is: the
 * cluster then asks for consent on its login screen, and the first pin never moves a consent to another server. The
 * cluster is renewed, so its screens connect with the new pin without a retry. The log line, the pin, the consent and
 * the renewal are one step that a cancel cannot cut in half.
 */
@Inject
class PinServerCa(
    private val clusters: ClusterRepository,
    private val consent: IdentityConsentStore,
    private val clock: Clock,
    private val log: SecurityLog,
    private val sessions: ClusterSessions,
) {
    suspend operator fun invoke(id: ClusterId, fingerprint: CaFingerprint): Outcome<Unit> {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        if (config.endpoint.tls !is TlsMode.Verified) return Outcome.Failure(KubeFailure.Unexpected("Only verified TLS has a pin"))
        val current = config.endpoint.pin
        if (current == fingerprint) return Outcome.Success(Unit)
        if (current != null) return Outcome.Failure(KubeFailure.CaChanged(current, fingerprint))
        // One step that a cancel (Back while it is written) cannot cut in half: no CA_PINNED line without its pin, no pin
        // whose consent still names no CA, and the cluster's screens renewed with it.
        return withContext(NonCancellable) {
            // Logged before it is saved, as ChangeLoginRedirect does: trust that cannot be logged is not given.
            if (!log.tryRecord(SecurityEvent(clock.now(), SecurityEventKind.CA_PINNED, id, "${fingerprint.display} (confirmed)"))) {
                return@withContext Outcome.Failure(KubeFailure.Unexpected("The change could not be written to the security log"))
            }
            clusters.save(config.copy(endpoint = config.endpoint.withPin(fingerprint)))
            val auth = config.auth
            val origin = config.endpoint.origin
            if (auth is AuthRef.Oidc && consent.allowed(auth.identity).any { it.origin == origin && it.caFingerprint == null }) {
                consent.allow(auth.identity, ServerBinding(config.endpoint.origin, fingerprint))
            }
            sessions.renew(listOf(id), resolved = true)
            Outcome.Success(Unit)
        }
    }
}
