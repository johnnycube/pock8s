package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.tryRecord
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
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
 * [ProbeServer] and pins it. Nothing else pins a first CA: the session gate refuses a cluster without one. Only a
 * cluster without a pin can be pinned here; replacing a pin is a trust change that needs re-authentication, so a
 * different fingerprint fails with [KubeFailure.CaChanged] and the screen moves to [AcceptCaChange].
 *
 * It binds an OIDC consent for this server that names no CA yet to this one, so a later server with another CA needs
 * consent again. A consent already bound to another CA, by a cluster that shares the login, is left as it is: the
 * cluster then asks for consent on its login screen, and the first pin never moves a consent to another server. The
 * cluster is renewed, so its screens connect with the new pin without a retry. The log line, the pin, the consent and
 * the renewal are one step that a cancel cannot cut in half. The database may still fail half way, so the consent is bound
 * before the pin is saved: a failed consent write leaves the cluster unpinned, the session gate refuses it, and the trust
 * screen offers the first pin again; a failed pin write leaves a consent bound to a CA the cluster does not have yet,
 * which covers no server with another CA. Neither half lets a consent that names no CA stand beside a pin. A pin found
 * saved already beside such a consent (stored by an older version) is finished by a try with the same fingerprint.
 *
 * The demo cluster has no server, so there is no CA to pin.
 */
@Inject
class PinServerCa(
    private val clusters: ClusterRepository,
    private val consent: IdentityConsentStore,
    private val clock: Clock,
    private val log: SecurityLog,
    private val sessions: ClusterSessions,
) {
    suspend operator fun invoke(id: ClusterId, fingerprint: CaFingerprint): Outcome<Unit> = caught(saving = true) {
        if (id.isDemo) return Outcome.Failure(KubeFailure.Unexpected("The demo cluster has no server to trust"))
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        if (config.endpoint.tls !is TlsMode.Verified) return Outcome.Failure(KubeFailure.Unexpected("Only verified TLS has a pin"))
        val current = config.endpoint.pin
        if (current != null && current != fingerprint) return Outcome.Failure(KubeFailure.CaChanged(current, fingerprint))
        // One step that a cancel (Back while it is written) cannot cut in half: no CA_PINNED line without its pin, no pin
        // whose consent still names no CA, and the cluster's screens renewed with it.
        return withContext(NonCancellable) {
            // Logged before it is saved, as ChangeLoginRedirect does: trust that cannot be logged is not given.
            if (current == null &&
                !log.tryRecord(SecurityEvent(clock.now(), SecurityEventKind.CA_PINNED, id, "${fingerprint.display} (confirmed)"))
            ) {
                return@withContext Outcome.Failure(KubeFailure.Unexpected("The change could not be written to the security log"))
            }
            // The consent first: if the pin's write fails after it, the consent names a CA and covers no other server; the
            // other order would leave a pin beside a consent that covers any CA, and the trust screen no Pin to finish it.
            val bound = bindConsent(config, fingerprint)
            if (current == null) clusters.save(config.copy(endpoint = config.endpoint.withPin(fingerprint)))
            if (current == null || bound) beyondStorage(StepSentences.RECONNECT) { sessions.renew(listOf(id), resolved = true) }
            Outcome.Success(Unit)
        }
    }

    /** Binds the login's consent for this server that names no CA yet to [fingerprint]. Returns whether there was one. */
    private suspend fun bindConsent(config: ClusterConfig, fingerprint: CaFingerprint): Boolean {
        val auth = config.auth
        val origin = config.endpoint.origin
        if (auth !is AuthRef.Oidc || consent.allowed(auth.identity).none { it.origin == origin && it.caFingerprint == null }) return false
        consent.allow(auth.identity, ServerBinding(origin, fingerprint))
        return true
    }
}
