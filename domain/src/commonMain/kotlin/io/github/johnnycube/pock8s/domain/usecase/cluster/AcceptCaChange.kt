package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.AuthorizeSecuritySettings
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.SecuritySettings
import io.github.johnnycube.pock8s.domain.guard.SettingsDecision
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The user confirms a changed CA after a [KubeFailure.CaChanged]. A new pin is a trust change, so it goes through
 * [AuthorizeSecuritySettings] like every other one: re-authentication, then an audit entry with both fingerprints.
 *
 * Once allowed it re-pins, moves the OIDC consent for this server from the old CA to the new one (the user already trusts
 * this server, so a second consent prompt would only teach them to click through; a consent bound to a third CA is another
 * server's and stays) and renews the session, so the next connection uses
 * the new pin and the cluster's screens reconnect by themselves. Same two-step protocol as [ChangeClusterSafety].
 *
 * The database may fail half way. The consent is written before the pin, so a failed consent write changes nothing, and a
 * failed pin write leaves the consent bound to the CA the user accepted, which covers no server with another one. The
 * cluster keeps its old pin either way, and the trust screen offers the change again.
 *
 * The demo cluster has no server, so there is no CA to accept, and nobody is asked to authenticate for one.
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
        if (id.isDemo) return Outcome.Failure(KubeFailure.Unexpected("The demo cluster has no server to trust"))
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        if (config.endpoint.tls !is TlsMode.Verified) return Outcome.Failure(KubeFailure.Unexpected("Only verified TLS has a pin"))
        val updated = config.copy(endpoint = config.endpoint.withPin(presented))
        if (updated == config) return Outcome.Success(SettingsDecision.Allowed(emptyList()))

        // One step that a cancel (Back while it is written) cannot cut in half, as the first pin of [PinServerCa] is.
        return withContext(NonCancellable) {
            val decision = authorize(id, SecuritySettings.of(config, sha256), SecuritySettings.of(updated, sha256), proof)
            if (decision !is SettingsDecision.Allowed) return@withContext Outcome.Success(decision)
            // The consent first: if its write fails, the old pin stays, the screen's "could not save" is true and the next
            // try does both. The other order kept the new pin behind that message, and the next try had nothing left to do.
            moveConsent(config, presented)
            clusters.save(updated)
            beyondStorage(StepSentences.RECONNECT) { sessions.renew(listOf(id), resolved = true) }
            Outcome.Success(decision)
        }
    }

    /** Only a consent that was this server's. Two clusters can have one address and different CAs, and share a login. */
    private suspend fun moveConsent(before: ClusterConfig, presented: CaFingerprint) {
        val auth = before.auth as? AuthRef.Oidc ?: return
        val origin = before.endpoint.origin
        val moves = consent.allowed(auth.identity).any {
            it.origin == origin && (it.caFingerprint == null || it.caFingerprint == before.endpoint.pin)
        }
        if (moves) consent.allow(auth.identity, ServerBinding(origin, presented))
    }
}
