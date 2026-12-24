package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.AuthorizeSecuritySettings
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.SecuritySettings
import io.github.johnnycube.pock8s.domain.guard.SettingsDecision
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore

/**
 * The user confirms a changed CA after a [KubeFailure.CaChanged]. A new pin is a trust change, so it goes through
 * [AuthorizeSecuritySettings] like every other one: re-authentication, then an audit entry with both fingerprints.
 *
 * Once allowed it re-pins, moves the OIDC consent for this server from the old CA to the new one (the user already trusts
 * this server, so a second consent prompt would only teach them to click through; a consent bound to a third CA is another
 * server's and stays) and renews the session, so the next connection uses
 * the new pin and the cluster's screens reconnect by themselves. Same two-step protocol as [ChangeClusterSafety].
 */
@Inject
class AcceptCaChange(
    private val clusters: ClusterRepository,
    private val authorize: AuthorizeSecuritySettings,
    private val sha256: Sha256,
    private val consent: IdentityConsentStore,
    private val sessions: ClusterSessions,
) {
    suspend operator fun invoke(
        id: ClusterId,
        presented: CaFingerprint,
        proof: ReauthProof? = null,
    ): Outcome<SettingsDecision> = caught(saving = true) {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        if (config.endpoint.tls !is TlsMode.Verified) return Outcome.Failure(KubeFailure.Unexpected("Only verified TLS has a pin"))
        val updated = config.copy(endpoint = config.endpoint.withPin(presented))
        if (updated == config) return Outcome.Success(SettingsDecision.Allowed(emptyList()))

        val decision = authorize(id, SecuritySettings.of(config, sha256), SecuritySettings.of(updated, sha256), proof)
        if (decision !is SettingsDecision.Allowed) return Outcome.Success(decision)
        clusters.save(updated)
        val auth = config.auth
        // Only a consent that was this server's. Two clusters can have one address and different CAs, and share a login.
        val before = config.endpoint
        val moves = auth is AuthRef.Oidc && consent.allowed(auth.identity).any {
            it.origin == before.origin && (it.caFingerprint == null || it.caFingerprint == before.pin)
        }
        if (auth is AuthRef.Oidc && moves) {
            consent.allow(auth.identity, ServerBinding(config.endpoint.origin, presented))
        }
        beyondStorage(StepSentences.RECONNECT) { sessions.renew(listOf(id), resolved = true) }
        return Outcome.Success(decision)
    }
}
