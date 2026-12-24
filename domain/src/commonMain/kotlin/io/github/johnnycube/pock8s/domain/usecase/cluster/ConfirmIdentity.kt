package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * The answer to [KubeFailure.ClientKeyNeedsAuthentication]: shows the phone's prompt and, once it passed, opens the
 * cluster's session again, so the screen that showed the failure asks the server anew by itself. The prompt is what lets
 * the Keystore use the key; a key that is still refused after it shows the same failure again.
 */
@Inject
class ConfirmIdentity(private val prompt: ReauthPrompt, private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId): Outcome<Unit> =
        when (val passed = prompt.authenticate(ReauthPurpose.UseClientKey(cluster))) {
            is Outcome.Failure -> passed
            is Outcome.Success -> {
                sessions.renew(listOf(cluster), resolved = true)
                Outcome.Success(Unit)
            }
        }
}
