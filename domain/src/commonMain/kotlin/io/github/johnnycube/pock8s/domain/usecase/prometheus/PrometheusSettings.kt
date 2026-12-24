package io.github.johnnycube.pock8s.domain.usecase.prometheus

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSettingsRead
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.SettingsWrite
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ClusterSettingsStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.caught
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** What the user set for one cluster, for its settings page. */
@Inject
class ObserveClusterSettings(private val store: ClusterSettingsStore) {
    operator fun invoke(cluster: ClusterId): Flow<ClusterSettingsRead> = store.observe(cluster)
}

/**
 * Where a cluster's charts come from: looked for, the user's endpoint, or nowhere. Towards the cluster this only reads,
 * and the cluster's RBAC still decides what, so it asks for no re-authentication. A change brings a warning put away back:
 * whoever changes the setting wants to know what came of it.
 */
@Inject
class ChangePrometheusMode(private val store: ClusterSettingsStore, private val detections: PrometheusDetections) {
    suspend operator fun invoke(cluster: ClusterId, mode: PrometheusMode): Outcome<Unit> {
        if (mode == PrometheusMode.UNREADABLE) return Outcome.Failure(KubeFailure.Unexpected("This is no choice for the charts"))
        return store.change(cluster, detections) { if (it.mode == mode) it else it.copy(mode = mode, dismissed = null) }
    }
}

/** Stores the endpoint the user entered or picked, and reads the charts from it. An invalid one is refused, never stored. */
@Inject
class SavePrometheusEndpoint(private val store: ClusterSettingsStore, private val detections: PrometheusDetections) {
    suspend operator fun invoke(cluster: ClusterId, endpoint: PrometheusEndpoint): Outcome<Unit> {
        if (!endpoint.isValid) return Outcome.Failure(KubeFailure.InvalidName(endpoint.label))
        return store.change(cluster, detections) { old ->
            val new = old.copy(mode = PrometheusMode.CUSTOM, endpoint = endpoint)
            if (new == old) old else new.copy(dismissed = null)
        }
    }
}

/**
 * Hides the warning of one cause for a cluster, or shows every warning again ([warning] null). The detection goes on, and a
 * warning with another cause is shown.
 */
@Inject
class DismissPrometheusWarning(private val store: ClusterSettingsStore, private val detections: PrometheusDetections) {
    suspend operator fun invoke(cluster: ClusterId, warning: PrometheusWarning?): Outcome<Unit> =
        store.change(cluster, detections) { it.copy(dismissed = warning) }
}

/** What is known of a cluster's Prometheus, for its settings page. Sends nothing. */
@Inject
class ObservePrometheusDetection(private val detections: PrometheusDetections) {
    operator fun invoke(cluster: ClusterId): Flow<DetectionStatus> = detections.status(cluster)
}

/**
 * Asks for a cluster's Prometheus now, whatever is remembered. The setting is read here, so a screen that is behind cannot
 * start a request for a cluster whose charts are off; it is null then.
 */
@Inject
class DetectPrometheus(
    private val sessions: ClusterSessions,
    private val store: ClusterSettingsStore,
    private val detections: PrometheusDetections,
) {
    suspend operator fun invoke(cluster: ClusterId): Outcome<PrometheusDetection?> = caught(saving = false) {
        val choice = PrometheusChoice.of(store.observe(cluster).first().settings.prometheus)
        if (!choice.mode.reads) return Outcome.Success(null)
        return when (val opened = sessions.open(cluster)) {
            is Outcome.Failure -> opened
            is Outcome.Success -> Outcome.Success(detections.look(opened.value, choice, again = true))
        }
    }
}

/** Stores [change], and drops what the detection knows when it was asked for another choice. */
private suspend fun ClusterSettingsStore.change(
    cluster: ClusterId,
    detections: PrometheusDetections,
    change: (PrometheusSetting) -> PrometheusSetting,
): Outcome<Unit> = caught(saving = true) {
    var changed = false
    val write = update(cluster) { settings ->
        val prometheus = change(settings.prometheus)
        changed = PrometheusChoice.of(prometheus) != PrometheusChoice.of(settings.prometheus)
        settings.copy(prometheus = prometheus)
    }
    return when (write) {
        SettingsWrite.SAVED -> {
            if (changed) detections.forget(cluster)
            Outcome.Success(Unit)
        }
        SettingsWrite.DAMAGED ->
            Outcome.Failure(KubeFailure.Unexpected("The saved settings of this cluster cannot be read, so nothing was changed"))
        SettingsWrite.TOO_LARGE ->
            Outcome.Failure(KubeFailure.Unexpected("The saved settings of this cluster have no room for this, so nothing was changed"))
        SettingsWrite.CLUSTER_GONE -> Outcome.Failure(KubeFailure.Unexpected("This cluster was removed"))
    }
}
