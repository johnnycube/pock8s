package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlinx.coroutines.flow.first
import kotlin.time.Clock

/**
 * Removes a cluster with everything that belongs to it (A3, security finding 22): its port-forwards, its live session, its vault entries,
 * its consent binding, the active-cluster selection, and its database rows. When it was the last cluster of an OIDC
 * identity, the identity is logged out (refresh token revoked where supported) and deleted with its vault entries.
 * Idempotent: removing an unknown cluster succeeds.
 */
@Inject
class RemoveCluster(
    private val clusters: ClusterRepository,
    private val identities: IdentityRepository,
    private val consent: IdentityConsentStore,
    private val vault: CredentialVault,
    private val sessions: ClusterSessions,
    private val navigation: NavigationStateStore,
    private val oidc: OidcLogin,
    private val clock: Clock,
    private val log: SecurityLog,
    private val forwards: PortForwards,
) {
    suspend operator fun invoke(id: ClusterId): Outcome<Unit> {
        forwards.stopCluster(id, PortForwardStopReason.CLUSTER_REMOVED)
        sessions.dispose(id)
        val config = clusters.find(id) ?: return Outcome.Success(Unit)
        config.auth.vaultRefs.forEach { vault.delete(it) }
        val auth = config.auth
        if (auth is AuthRef.Oidc) {
            val others = clusters.observeAll().first().filter { it.id != id && it.auth == auth }
            if (others.none { it.endpoint.origin == config.endpoint.origin }) consent.revoke(auth.identity, config.endpoint.origin)
            if (others.isEmpty()) removeIdentity(auth.identity)
        }
        navigation.saveSelection(navigation.selection().first().forget(id))
        clusters.remove(id)
        log.record(SecurityEvent(clock.now(), SecurityEventKind.CLUSTER_REMOVED, id, config.name))
        return Outcome.Success(Unit)
    }

    private suspend fun removeIdentity(identity: IdentityId) {
        // Revocation is best effort: an unreachable provider must not keep the identity alive on the device.
        oidc.logout(identity)
        consent.removeAll(identity)
        VaultRef.Purpose.entries.forEach { vault.delete(VaultRef.forIdentity(identity, it)) }
        identities.remove(identity)
        log.record(SecurityEvent(clock.now(), SecurityEventKind.IDENTITY_REMOVED, detail = identity.value))
    }
}
