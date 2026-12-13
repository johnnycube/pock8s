package io.github.johnnycube.pock8s.domain.usecase.reveal

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ManifestDocument

/**
 * Opens a reveal of a manifest's sealed Secret (M4-8 design 6.3, step A6): the screen prompts for
 * `ReauthPurpose.RevealSecretValues(cluster, ref, SecretReveals.sealedUid(sealed))` and calls this right after with the
 * proof. As [OpenSecretReveal], with a private constructor; the graph builds the one instance.
 */
@Inject
class OpenSealedReveal private constructor(private val reveals: SecretReveals) {
    suspend operator fun invoke(document: ManifestDocument, proof: ReauthProof): RevealOpening = reveals.openSealed(document, proof)

    companion object {
        /** The opener of [reveals], for `domain-testing`'s `TestWriteAuthority` only. */
        @SecondWriteAuthority
        fun forTests(reveals: SecretReveals): OpenSealedReveal = OpenSealedReveal(reveals)
    }
}
