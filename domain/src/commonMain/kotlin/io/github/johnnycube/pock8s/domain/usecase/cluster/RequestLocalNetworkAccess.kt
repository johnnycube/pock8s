package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.LocalNetworkAccess
import kotlinx.coroutines.flow.first

/**
 * The "Grant access" action of a [io.github.johnnycube.pock8s.domain.model.KubeFailure.LocalNetworkDenied] screen. The
 * screen has already said why the app asks, so this goes straight to the system dialog; once Android no longer shows it
 * ("don't ask again"), to the app's settings instead, the only place left where the user can allow it.
 *
 * Afterwards the clusters without a live session are renewed: the gate refused exactly those, so every screen that
 * shows the failure opens again by itself and either connects or shows the failure with the next step. Once access is
 * granted, so are the live ones whose login needed it: they opened with an ID token that was still good, and its refresh
 * was refused since. Those are the cluster whose failure the user resolves (`asking`), wherever its issuer is, because the
 * token endpoint alone may be on the local network, and every cluster whose issuer is. The other live sessions are left
 * alone, with their terminals and port-forwards. Returns the permission afterwards.
 */
@Inject
class RequestLocalNetworkAccess(
    private val access: LocalNetworkAccess,
    private val sessions: ClusterSessions,
    private val clusters: ClusterRepository,
    private val identities: IdentityRepository,
) {
    suspend operator fun invoke(asking: ClusterId): LocalNetworkPermission {
        val after = when (val now = access.permission()) {
            LocalNetworkPermission.NOT_ASKED, LocalNetworkPermission.DENIED -> access.request()
            LocalNetworkPermission.DENIED_PERMANENTLY -> access.openSettings()
            LocalNetworkPermission.GRANTED, LocalNetworkPermission.NOT_REQUIRED -> now
        }
        val live = sessions.live.value.map { it.clusterId }.toSet()
        // A database that cannot be read renews nothing: the screen that asked reads the cluster again and shows that failure.
        caught(saving = false) {
            val granted = after == LocalNetworkPermission.GRANTED
            val refused = clusters.observeAll().first()
                .filter { it.id !in live || (granted && (it.id == asking || logsInOverTheLocalNetwork(it))) }
                .map { it.id }
            if (refused.isNotEmpty()) sessions.renew(refused)
            Outcome.Success(Unit)
        }
        return after
    }

    private suspend fun logsInOverTheLocalNetwork(cluster: ClusterConfig): Boolean {
        val login = (cluster.auth as? AuthRef.Oidc)?.let { identities.find(it.identity) } ?: return false
        return login.provider?.let { access.isOnLocalNetwork(it.host) } == true
    }
}
