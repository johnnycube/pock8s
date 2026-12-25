package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ConfirmationSetting
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What the screen must show before a write: the confirmation it needs, or why it cannot be confirmed now. */
sealed interface WritePlan {
    /**
     * Ask for [friction], then pass the answer to [WriteGate]. [cluster] is the stored profile, for the confirmation's
     * colour and code. A hold in [friction] names the text to type instead where this cluster's settings ask for it.
     * [cancelDelay] is how long the snackbar waits after the confirmation (five seconds for a delete).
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
 *
 * The friction is the guard's, with the way the user chose to answer a hold on this cluster ([ConfirmationSetting]). The
 * choice is read here and nowhere near the guard, which takes both answers, and only for a write that asks for a hold. A
 * setting that cannot be read, or that its store does not answer within [SETTING_WAIT], asks for the text, the slower of
 * the two. The bound ends the wait for a store that suspends; it does not cut off a read of the database that blocks its
 * thread, which the read of the cluster just before would hang on as well.
 */
@Inject
class PlanWrite(
    private val clusters: ClusterRepository,
    private val guard: ActionGuard,
    private val settings: ClusterSettingsStore,
) {
    suspend operator fun invoke(cluster: ClusterId, request: ActionRequest): WritePlan {
        val profile = clusters.find(cluster)?.profile ?: return WritePlan.Failed(KubeFailure.UnknownCluster(cluster))
        // The friction of the strictest registration of the cluster's server, as the guard asks for it at the
        // confirmation; the plan names the cluster's own profile.
        val decision = guard.decide(request, cluster) ?: return WritePlan.Failed(KubeFailure.UnknownCluster(cluster))
        return when (decision) {
            is GuardDecision.Proceed -> {
                val typed = guard.typedInstead(request, decision.friction)
                val friction = if (typed != decision.friction && typesForHold(cluster)) typed else decision.friction
                WritePlan.Ready(profile, request, decision.tier, friction, decision.cancelDelay)
            }
            GuardDecision.RequiresWriteWindow -> WritePlan.NeedsWriteWindow(profile)
            is GuardDecision.Refused -> WritePlan.Refused(decision.reason)
        }
    }

    private suspend fun typesForHold(cluster: ClusterId): Boolean = try {
        withTimeoutOrNull(SETTING_WAIT) { settings.observe(cluster).first().settings.confirmation.hold.types } ?: true
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        true
    }

    companion object {
        /** How long a confirmation waits for the cluster's settings, which are read from the phone. */
        val SETTING_WAIT: Duration = 1.seconds
    }
}
