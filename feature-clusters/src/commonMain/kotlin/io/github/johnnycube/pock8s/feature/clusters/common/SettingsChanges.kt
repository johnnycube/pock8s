package io.github.johnnycube.pock8s.feature.clusters.common

import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.SettingsDecision
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.usecase.cluster.Reauthenticate

/**
 * The two-step protocol of `ChangeClusterSafety` and `AcceptCaChange` in one place: try without a proof; on
 * `RequiresReauth` ask for a proof of exactly that purpose and try once more with it. Only `Allowed` saves.
 */
object SettingsChanges {
    sealed interface Result {
        data object Saved : Result

        data object Cancelled : Result

        /** The rules forbid it, whatever the proof: production with insecure TLS, or a refused proof. */
        data class Refused(val violations: List<ClusterViolation> = emptyList()) : Result

        data class Failed(val failure: KubeFailure) : Result
    }

    suspend fun withReauth(reauthenticate: Reauthenticate, change: suspend (ReauthProof?) -> Outcome<SettingsDecision>): Result {
        val first = when (val outcome = change(null)) {
            is Outcome.Failure -> return failed(outcome.failure)
            is Outcome.Success -> outcome.value
        }
        val purpose = when (first) {
            is SettingsDecision.RequiresReauth -> first.purpose
            else -> return resultOf(first)
        }
        val proof = when (val prompt = reauthenticate(purpose)) {
            is Outcome.Failure -> {
                return if (prompt.failure == KubeFailure.AuthenticationCancelled) Result.Cancelled else failed(prompt.failure)
            }
            is Outcome.Success -> prompt.value
        }
        return when (val second = change(proof)) {
            is Outcome.Failure -> failed(second.failure)
            // A second RequiresReauth means the proof did not cover the change; never loop on the prompt.
            is Outcome.Success -> if (second.value is SettingsDecision.RequiresReauth) Result.Refused() else resultOf(second.value)
        }
    }

    private fun resultOf(decision: SettingsDecision): Result = when (decision) {
        is SettingsDecision.Allowed -> Result.Saved
        SettingsDecision.ProofRejected, is SettingsDecision.Forbidden -> Result.Refused()
        is SettingsDecision.RequiresReauth -> Result.Refused()
    }

    private fun failed(failure: KubeFailure): Result =
        if (failure is KubeFailure.PolicyViolation) Result.Refused(failure.violations) else Result.Failed(failure)
}
