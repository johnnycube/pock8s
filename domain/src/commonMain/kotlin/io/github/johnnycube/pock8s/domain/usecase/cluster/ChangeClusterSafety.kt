package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.AuthorizeSecuritySettings
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.SecuritySettings
import io.github.johnnycube.pock8s.domain.guard.SettingsDecision
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterRules
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/** Changes to a cluster's guard rails and trust. Null fields stay as they are. */
data class SafetyChange(
    val environment: Environment? = null,
    val writePolicy: WritePolicy? = null,
    val server: ServerAddress? = null,
    val tls: TlsMode? = null,
    /** Whether exec and port-forward count as writes. Turning it off needs re-authentication. */
    val execCountsAsWrite: Boolean? = null,
)

/**
 * The only way to change environment, write policy, whether exec and port-forward count as writes, server or TLS
 * trust of a stored cluster (decision 0001).
 *
 * The guard decides: the stored [io.github.johnnycube.pock8s.domain.model.ClusterConfig] is mapped onto
 * [SecuritySettings] before and after, and [AuthorizeSecuritySettings] asks for a re-authentication proof for anything
 * that lowers protection and logs it. Call without a proof first; on [SettingsDecision.RequiresReauth] prompt for that
 * purpose and call again with the proof. Only [SettingsDecision.Allowed] saves.
 *
 * The cluster invariants run first, so a change that would break one (production with insecure TLS, credentials over
 * http) fails as a [KubeFailure.PolicyViolation] before anyone is prompted. Only new violations count: a stored cluster
 * that already breaks a rule can still be made safer. A trust change renews the live session, so no connection keeps
 * running on the old trust and the cluster's screens reconnect on the new one. The demo cluster has no server, so only its
 * guard rails change here.
 */
@Inject
class ChangeClusterSafety(
    private val clusters: ClusterRepository,
    private val authorize: AuthorizeSecuritySettings,
    private val sha256: Sha256,
    private val sessions: ClusterSessions,
) {
    suspend operator fun invoke(
        id: ClusterId,
        change: SafetyChange,
        proof: ReauthProof? = null,
    ): Outcome<SettingsDecision> = caught(saving = true) {
        if (id.isDemo && (change.server != null || change.tls != null)) {
            return Outcome.Failure(KubeFailure.Unexpected("The demo cluster has no server to change"))
        }
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        val profile = config.profile
        val updated = config.copy(
            profile = profile.copy(
                environment = change.environment ?: profile.environment,
                writePolicy = change.writePolicy ?: profile.writePolicy,
                execCountsAsWrite = change.execCountsAsWrite ?: profile.execCountsAsWrite,
            ),
            endpoint = config.endpoint.copy(server = change.server ?: config.endpoint.server, tls = change.tls ?: config.endpoint.tls),
        )
        if (updated == config) return Outcome.Success(SettingsDecision.Allowed(emptyList()))
        val introduced = ClusterRules.violations(updated) - ClusterRules.violations(config).toSet()
        if (introduced.isNotEmpty()) return Outcome.Failure(KubeFailure.PolicyViolation(introduced))

        val decision = authorize(id, SecuritySettings.of(config, sha256), SecuritySettings.of(updated, sha256), proof)
        if (decision is SettingsDecision.Allowed) {
            clusters.save(updated)
            if (updated.endpoint != config.endpoint) beyondStorage(StepSentences.RECONNECT) { sessions.renew(listOf(id)) }
        }
        return Outcome.Success(decision)
    }
}
