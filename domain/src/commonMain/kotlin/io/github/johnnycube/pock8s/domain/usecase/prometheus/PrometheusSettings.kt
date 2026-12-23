package io.github.johnnycube.pock8s.domain.usecase.prometheus

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.port.PrometheusSettingsStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.caught
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** The Prometheus opt-in of one cluster and the Service chosen (M7-4), for the cluster's settings. */
@Inject
class ObservePrometheusSetting(private val store: PrometheusSettingsStore) {
    operator fun invoke(cluster: ClusterId): Flow<PrometheusSetting> = store.observe(cluster)
}

/**
 * Turns the Prometheus charts of a cluster on or off (M7-4). Off is the default and forgets the chosen Service; on starts
 * without one, so the detection offers what it finds. Read only towards the cluster, so no re-authentication: turning it on
 * lets the app read through `services/proxy`, which the cluster's RBAC still decides.
 */
@Inject
class ChangePrometheusEnabled(private val store: PrometheusSettingsStore) {
    suspend operator fun invoke(cluster: ClusterId, enabled: Boolean): Outcome<Unit> = caught(saving = true) {
        if (store.observe(cluster).first().enabled == enabled) return Outcome.Success(Unit)
        store.save(cluster, PrometheusSetting(enabled = enabled))
        return Outcome.Success(Unit)
    }
}

/**
 * Stores the Service the user picked among those the detection offered, or forgets the choice ([source] null). Only while
 * the charts are on: a choice for a cluster that has them off is refused, so a stale screen cannot turn them on.
 */
@Inject
class ChoosePrometheusSource(private val store: PrometheusSettingsStore) {
    suspend operator fun invoke(cluster: ClusterId, source: PrometheusSource?): Outcome<Unit> = caught(saving = true) {
        if (source != null && !source.isValid) return Outcome.Failure(KubeFailure.InvalidName(source.label))
        val current = store.observe(cluster).first()
        if (!current.enabled) return Outcome.Failure(KubeFailure.Unexpected("Prometheus charts are off for this cluster"))
        store.save(cluster, current.copy(source = source))
        return Outcome.Success(Unit)
    }
}
