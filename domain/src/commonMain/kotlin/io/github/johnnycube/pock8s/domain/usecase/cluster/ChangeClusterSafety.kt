package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterRules
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ReauthReason
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.port.UserAuthenticator
import kotlin.time.Clock

/** Changes to a cluster's guard rails and trust. Null fields stay as they are. */
data class SafetyChange(
    val environment: Environment? = null,
    val writePolicy: WritePolicy? = null,
    val server: ServerAddress? = null,
    val tls: TlsMode? = null,
)

/**
 * The only way to change environment, write policy, server or TLS trust of a cluster (decision 0001): lowering the
 * environment or policy, enabling insecure TLS, or changing server, CA or pin needs re-authentication and is logged.
 * Raising protection needs nothing. Production never accepts insecure TLS. A trust change closes the live session,
 * so no connection keeps running on the old trust.
 */
@Inject
class ChangeClusterSafety(
    private val clusters: ClusterRepository,
    private val authenticator: UserAuthenticator,
    private val sessions: ClusterSessions,
    private val clock: Clock,
    private val log: SecurityLog,
) {
    suspend operator fun invoke(id: ClusterId, change: SafetyChange): Outcome<ClusterConfig> {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        val profile = config.profile
        val updated = config.copy(
            profile = profile.copy(
                environment = change.environment ?: profile.environment,
                writePolicy = change.writePolicy ?: profile.writePolicy,
            ),
            endpoint = config.endpoint.copy(server = change.server ?: config.endpoint.server, tls = change.tls ?: config.endpoint.tls),
        )
        if (updated == config) return Outcome.Success(config)
        val violations = ClusterRules.violations(updated)
        if (violations.isNotEmpty()) return Outcome.Failure(KubeFailure.PolicyViolation(violations))

        val reasons = reasonsFor(config, updated)
        if (reasons.isNotEmpty()) {
            val auth = authenticator.reauthenticate(reasons.first())
            if (auth is Outcome.Failure) return auth
        }
        clusters.save(updated)
        val trustChanged = updated.endpoint != config.endpoint
        if (trustChanged) sessions.dispose(id)
        val kind = when {
            ReauthReason.LOWER_ENVIRONMENT in reasons || ReauthReason.LOWER_WRITE_POLICY in reasons -> SecurityEventKind.SAFETY_LOWERED
            trustChanged -> SecurityEventKind.TRUST_CHANGED
            else -> SecurityEventKind.SAFETY_RAISED
        }
        log.record(SecurityEvent(clock.now(), kind, id, describe(config, updated)))
        return Outcome.Success(updated)
    }

    private fun reasonsFor(old: ClusterConfig, new: ClusterConfig): List<ReauthReason> = buildList {
        if (new.profile.environment.strictness < old.profile.environment.strictness) add(ReauthReason.LOWER_ENVIRONMENT)
        if (new.profile.writePolicy.strictness < old.profile.writePolicy.strictness) add(ReauthReason.LOWER_WRITE_POLICY)
        if (new.endpoint.tls.isInsecure && !old.endpoint.tls.isInsecure) add(ReauthReason.ENABLE_INSECURE_TLS)
        if (new.endpoint != old.endpoint && ReauthReason.ENABLE_INSECURE_TLS !in this) add(ReauthReason.CHANGE_SERVER_OR_TRUST)
    }

    private fun describe(old: ClusterConfig, new: ClusterConfig): String = buildList {
        if (old.profile.environment != new.profile.environment) add("environment ${old.profile.environment} -> ${new.profile.environment}")
        if (old.profile.writePolicy != new.profile.writePolicy) add("policy ${old.profile.writePolicy} -> ${new.profile.writePolicy}")
        if (old.endpoint.server != new.endpoint.server) add("server ${old.endpoint.server.url} -> ${new.endpoint.server.url}")
        if (old.endpoint.tls != new.endpoint.tls) add("tls ${old.endpoint.tls::class.simpleName} -> ${new.endpoint.tls::class.simpleName}")
    }.joinToString("; ")
}
