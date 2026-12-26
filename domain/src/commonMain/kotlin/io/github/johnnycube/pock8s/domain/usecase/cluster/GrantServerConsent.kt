package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.tryRecord
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlinx.coroutines.flow.first
import kotlin.time.Clock

/**
 * The user accepted the blocking consent screen of a `ConsentRequired` failure: the cluster's server joins its
 * identity's allow-list, bound to the pinned CA when there is one. The clusters of the identity on that server are
 * renewed, so their screens get past the gate without a retry.
 */
@Inject
class GrantServerConsent(
    private val clusters: ClusterRepository,
    private val consent: IdentityConsentStore,
    private val clock: Clock,
    private val log: SecurityLog,
    private val sessions: ClusterSessions,
) {
    suspend operator fun invoke(id: ClusterId): Outcome<Unit> = caught(saving = true) {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        val auth = config.auth as? AuthRef.Oidc ?: return Outcome.Failure(KubeFailure.Unexpected("Cluster uses no OIDC identity"))
        // Read before anything is written: a read that fails after the save would call a consent that is given not saved.
        val covered = clusters.observeAll().first().filter { it.auth == auth && it.endpoint.origin == config.endpoint.origin }
        // Logged before it is saved, as ChangeLoginRedirect does: trust that cannot be logged is not given.
        if (!log.tryRecord(SecurityEvent(clock.now(), SecurityEventKind.SERVER_CONSENT_GRANTED, id, config.endpoint.origin.toString()))) {
            return Outcome.Failure(KubeFailure.Unexpected("The change could not be written to the security log"))
        }
        consent.allow(auth.identity, ServerBinding.of(config.endpoint))
        beyondStorage(StepSentences.RECONNECT) { sessions.renew(covered.map { it.id } + id, resolved = true) }
        return Outcome.Success(Unit)
    }
}
