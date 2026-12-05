package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.Outcome

/**
 * The second step of the re-authentication protocol: after `RequiresReauth(purpose)` the screen asks for a proof of
 * exactly that purpose and repeats its change with it. The proof is good once, for that purpose, for 30 seconds.
 */
@Inject
class Reauthenticate(private val prompt: ReauthPrompt) {
    suspend operator fun invoke(purpose: ReauthPurpose): Outcome<ReauthProof> = prompt.authenticate(purpose)
}
