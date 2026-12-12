package io.github.johnnycube.pock8s.domain.usecase.reveal

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ObjectRef

/**
 * Opens a reveal of one Secret's values (M4-12): the screen prompts for
 * `ReauthPurpose.RevealSecretValues(cluster, ref, uid)` and calls this right after with the proof. One verification
 * opens one Secret, for two minutes; each value is then shown by its own tap ([RevealSecretValue]).
 *
 * The constructor is private: the graph builds the one instance on its one [SecretReveals], and tests get one from
 * `domain-testing`'s `TestWriteAuthority`.
 */
@Inject
class OpenSecretReveal private constructor(private val reveals: SecretReveals) {
    suspend operator fun invoke(cluster: ClusterId, ref: ObjectRef, uid: String, proof: ReauthProof): RevealOpening =
        reveals.open(cluster, ref, uid, proof)

    companion object {
        /** The opener of [reveals], for `domain-testing`'s `TestWriteAuthority` only. */
        @SecondWriteAuthority
        fun forTests(reveals: SecretReveals): OpenSecretReveal = OpenSecretReveal(reveals)
    }
}
