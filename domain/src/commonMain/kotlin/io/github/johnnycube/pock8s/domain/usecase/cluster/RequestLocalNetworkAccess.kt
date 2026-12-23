package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.LocalNetworkAccess
import kotlinx.coroutines.flow.first

/**
 * The "Grant access" action of a [io.github.johnnycube.pock8s.domain.model.KubeFailure.LocalNetworkDenied] screen. The
 * screen has already said why the app asks, so this goes straight to the system dialog; once Android no longer shows it
 * ("don't ask again"), to the app's settings instead, the only place left where the user can allow it.
 *
 * Afterwards the clusters without a live session are renewed: the gate refused exactly those, so every screen that
 * shows the failure opens again by itself and either connects or shows the failure with the next step. Live sessions
 * are left alone; they never needed the permission. Returns the permission afterwards.
 */
@Inject
class RequestLocalNetworkAccess(
    private val access: LocalNetworkAccess,
    private val sessions: ClusterSessions,
    private val clusters: ClusterRepository,
) {
    suspend operator fun invoke(): LocalNetworkPermission {
        val after = when (val now = access.permission()) {
            LocalNetworkPermission.NOT_ASKED, LocalNetworkPermission.DENIED -> access.request()
            LocalNetworkPermission.DENIED_PERMANENTLY -> access.openSettings()
            LocalNetworkPermission.GRANTED, LocalNetworkPermission.NOT_REQUIRED -> now
        }
        val live = sessions.live.value.map { it.clusterId }.toSet()
        // A database that cannot be read renews nothing: the screen that asked reads the cluster again and shows that failure.
        caught("Reading the stored clusters") {
            val refused = clusters.observeAll().first().map { it.id }.filterNot { it in live }
            if (refused.isNotEmpty()) sessions.renew(refused)
            Outcome.Success(Unit)
        }
        return after
    }
}
