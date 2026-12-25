package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConfirmationSetting
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSettingsStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.asOutcome
import io.github.johnnycube.pock8s.domain.usecase.cluster.caught

/**
 * How the user answers a write of one cluster that asks for a hold: the button held, or the text typed. The guard takes both
 * answers whatever is stored here, so neither direction weakens anything: no re-authentication and no line in the security
 * log (decision 0006).
 */
@Inject
class ChangeHoldAnswer(private val store: ClusterSettingsStore) {
    suspend operator fun invoke(cluster: ClusterId, answer: HoldAnswer): Outcome<Unit> = caught(saving = true) {
        if (answer == HoldAnswer.UNREADABLE) return Outcome.Failure(KubeFailure.Unexpected("This is no way to confirm"))
        store.update(cluster) { it.copy(confirmation = ConfirmationSetting(answer)) }.asOutcome()
    }
}
