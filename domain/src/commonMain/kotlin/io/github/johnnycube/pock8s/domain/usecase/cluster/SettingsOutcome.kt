package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SettingsWrite

/** What a change of a cluster's settings document came to, for the settings page. */
internal fun SettingsWrite.asOutcome(): Outcome<Unit> = when (this) {
    SettingsWrite.SAVED -> Outcome.Success(Unit)
    SettingsWrite.DAMAGED ->
        Outcome.Failure(KubeFailure.Unexpected("The saved settings of this cluster cannot be read, so nothing was changed"))
    SettingsWrite.TOO_LARGE ->
        Outcome.Failure(KubeFailure.Unexpected("The saved settings of this cluster have no room for this, so nothing was changed"))
    SettingsWrite.CLUSTER_GONE -> Outcome.Failure(KubeFailure.Unexpected("This cluster was removed"))
}
