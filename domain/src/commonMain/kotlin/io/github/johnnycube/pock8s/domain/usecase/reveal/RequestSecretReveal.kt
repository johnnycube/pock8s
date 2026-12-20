package io.github.johnnycube.pock8s.domain.usecase.reveal

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome

/** How asking to show a Secret's values ended ([RequestSecretReveal]). */
sealed interface RevealRequest {
    /** The reveal is open for two minutes: each value is shown by its own tap ([RevealSecretValue]). */
    class Opened(val grant: RevealGrant) : RevealRequest {
        override fun toString(): String = "Opened($grant)"
    }

    /** The user dismissed the prompt. Nothing is shown. */
    data object Cancelled : RevealRequest

    /** The proof was refused: used, stale, or revoked by a trip to the background. Ask again. */
    data object ProofRejected : RevealRequest

    /** The app locked or went to the background between the prompt and the opening. Nothing is shown. */
    data object Interrupted : RevealRequest

    /** Only a Secret's values are shown, named by namespace, name and uid; nothing was asked. */
    data object NotASecret : RevealRequest

    data class Failed(val failure: KubeFailure) : RevealRequest
}

/**
 * Asks to show the values of one Secret (M4-12): a fresh prompt for exactly
 * `ReauthPurpose.RevealSecretValues(cluster, ref, uid)` (the Secret the screen read, by uid), then [OpenSecretReveal] with
 * the proof at once. The same on production and lab; no write window, no typed name. Every other way to a grant goes
 * through the same opener, which redeems only a proof of the app's verifier.
 */
@Inject
class RequestSecretReveal(private val prompt: ReauthPrompt, private val openSecretReveal: OpenSecretReveal) {
    suspend operator fun invoke(cluster: ClusterId, ref: ObjectRef, uid: String): RevealRequest {
        // A prompt that could open nothing is not shown.
        if (ref.kind != GroupKind.SECRET || ref.namespace.isNullOrEmpty() || ref.name.isEmpty() || uid.isEmpty() ||
            uid.startsWith(SecretReveals.SEALED_UID)
        ) {
            return RevealRequest.NotASecret
        }
        val proof = when (val answer = prompt.authenticate(ReauthPurpose.RevealSecretValues(cluster, ref, uid))) {
            is Outcome.Success -> answer.value
            is Outcome.Failure ->
                return if (answer.failure ==
                    KubeFailure.AuthenticationCancelled
                ) {
                    RevealRequest.Cancelled
                } else {
                    RevealRequest.Failed(answer.failure)
                }
        }
        return when (val opened = openSecretReveal(cluster, ref, uid, proof)) {
            is RevealOpening.Opened -> RevealRequest.Opened(opened.grant)
            RevealOpening.ProofRejected -> RevealRequest.ProofRejected
            RevealOpening.Interrupted -> RevealRequest.Interrupted
            RevealOpening.NotASecret -> RevealRequest.NotASecret
            RevealOpening.UnknownCluster -> RevealRequest.Failed(KubeFailure.UnknownCluster(cluster))
        }
    }
}
