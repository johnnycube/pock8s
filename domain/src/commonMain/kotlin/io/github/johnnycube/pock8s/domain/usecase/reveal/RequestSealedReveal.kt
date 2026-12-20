package io.github.johnnycube.pock8s.domain.usecase.reveal

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.Outcome

/**
 * Asks to show the sealed values of one Secret of a manifest (M4-8 design 6.3, step A6): a fresh prompt for this
 * manifest's Secret, `ReauthPurpose.RevealSecretValues(cluster, ref, "sealed:<nonce>")` (the prompt names the Secret,
 * its namespace and the cluster, as for a Secret on the cluster), then [OpenSealedReveal] with the proof at once. A proof
 * for a Secret on the cluster, or for another import of the same manifest, opens nothing here.
 */
@Inject
class RequestSealedReveal(private val prompt: ReauthPrompt, private val openSealedReveal: OpenSealedReveal) {
    suspend operator fun invoke(document: ManifestDocument): RevealRequest {
        val cluster = document.cluster
        val ref = document.target
        val sealed = document.sealed
        // A prompt that could open nothing is not shown.
        if (cluster == null || ref == null || sealed == null || ref.kind != GroupKind.SECRET || document.sealedValues.isEmpty()) {
            return RevealRequest.NotASecret
        }
        if (!sealed.holds()) return RevealRequest.Interrupted
        val purpose = ReauthPurpose.RevealSecretValues(cluster, ref, SecretReveals.sealedUid(sealed))
        val proof = when (val answer = prompt.authenticate(purpose)) {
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
        return when (val opened = openSealedReveal(document, proof)) {
            is RevealOpening.Opened -> RevealRequest.Opened(opened.grant)
            RevealOpening.ProofRejected -> RevealRequest.ProofRejected
            RevealOpening.Interrupted -> RevealRequest.Interrupted
            RevealOpening.NotASecret -> RevealRequest.NotASecret
            RevealOpening.UnknownCluster -> RevealRequest.Failed(KubeFailure.UnknownCluster(cluster))
        }
    }
}
