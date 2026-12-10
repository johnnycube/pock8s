package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlin.time.Duration

/** What the screen must show before a write: the confirmation it needs, or why it cannot be confirmed now. */
sealed interface WritePlan {
    /**
     * Ask for [friction], then pass the answer to [WriteGate]. [cluster] is the stored profile, for the confirmation's
     * colour and code. [cancelDelay] is how long the snackbar waits after the confirmation (five seconds for a delete).
     */
    data class Ready(
        val cluster: ClusterProfile,
        val request: ActionRequest,
        val tier: RiskTier,
        val friction: Friction,
        val cancelDelay: Duration,
    ) : WritePlan

    /** The cluster is read-only until a write window opens (`RequestWriteWindow`). Plan again after that. */
    data class NeedsWriteWindow(val cluster: ClusterProfile) : WritePlan

    /** No confirmation makes this request acceptable, for example a write that names no object. */
    data class Refused(val reason: String) : WritePlan

    data class Failed(val failure: KubeFailure) : WritePlan
}

/**
 * The first step of every write: what the user has to do for it. A plan is advice for the screen; [WriteGate] decides
 * again on its own when the confirmation comes back, so a plan that went stale cannot weaken anything.
 */
@Inject
class PlanWrite(private val clusters: ClusterRepository, private val guard: ActionGuard) {
    suspend operator fun invoke(cluster: ClusterId, request: ActionRequest): WritePlan {
        val profile = clusters.find(cluster)?.profile ?: return WritePlan.Failed(KubeFailure.UnknownCluster(cluster))
        // The friction of the strictest registration of the cluster's server, as the guard asks for it at the
        // confirmation; the plan names the cluster's own profile.
        val decision = guard.decide(request, cluster) ?: return WritePlan.Failed(KubeFailure.UnknownCluster(cluster))
        return when (decision) {
            is GuardDecision.Proceed -> WritePlan.Ready(profile, request, decision.tier, decision.friction, decision.cancelDelay)
            GuardDecision.RequiresWriteWindow -> WritePlan.NeedsWriteWindow(profile)
            is GuardDecision.Refused -> WritePlan.Refused(decision.reason)
        }
    }
}
