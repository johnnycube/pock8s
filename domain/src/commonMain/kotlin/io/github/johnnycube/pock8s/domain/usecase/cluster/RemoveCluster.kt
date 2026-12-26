package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.guard.tryRecord
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/**
 * Removes a cluster with everything that belongs to it: its write window, its port-forwards, its live session, its vault entries,
 * its consent binding, the active-cluster selection, and its database rows. When it was the last cluster of an OIDC
 * identity, the identity is logged out (refresh token revoked where supported) and deleted with its vault entries.
 * Idempotent: removing an unknown cluster succeeds.
 *
 * The provider may take long to answer the logout, so that runs before [ClusterStore.remove] and without its lock. An import
 * that shares the login meanwhile keeps it, logged out; a cluster whose removal fails stays and asks for a login.
 *
 * The window closes first, so a write that is confirmed and not yet sent is refused from the first step on. While the row is still
 * there, a prompt answered in that moment may open a window, and a screen that polls a session, which would keep the credentials in
 * memory. So both close again at the end, also when the removal fails or is cancelled: without the row neither opens any more.
 */
@Inject
class RemoveCluster(
    private val clusters: ClusterRepository,
    private val store: ClusterStore,
    private val sessions: ClusterSessions,
    private val navigation: NavigationStateStore,
    private val oidc: OidcLogin,
    private val clock: Clock,
    private val log: SecurityLog,
    private val forwards: PortForwards,
    private val window: WriteWindow,
) {
    /** Whether the removal goes through [store]; for the app's graph test. */
    fun removesThrough(store: ClusterStore): Boolean = this.store === store

    suspend operator fun invoke(id: ClusterId): Outcome<Unit> = caught(saving = true) {
        window.close(id)
        try {
            remove(id)
        } finally {
            window.close(id)
            withContext(NonCancellable) { beyondStorage(StepSentences.CLOSE_AGAIN) { sessions.dispose(id) } }
        }
    }

    private suspend fun remove(id: ClusterId): Outcome<Unit> {
        beyondStorage(StepSentences.CLOSE) {
            forwards.stopCluster(id, PortForwardStopReason.CLUSTER_REMOVED)
            sessions.dispose(id)
        }
        val config = clusters.find(id) ?: return Outcome.Success(Unit)
        val auth = config.auth
        // Revocation is best effort: an unreachable provider must not keep the identity alive on the device.
        // Counted from the column, as ClusterStore counts: a damaged row that still names the login keeps it logged in.
        if (auth is AuthRef.Oidc && (clusters.clustersNaming(auth.identity) - id).isEmpty()) {
            beyondStorage(StepSentences.LOGOUT) { oidc.logout(auth.identity) }
        }
        // From the first row on, the removal and its log lines are one step: the caller may leave the screen, and the log
        // must still say what went.
        return withContext(NonCancellable) { caught(saving = true) { removeStored(config) } }
    }

    private suspend fun removeStored(config: ClusterConfig): Outcome<Unit> {
        val auth = config.auth
        navigation.saveSelection(navigation.selection().first().forget(config.id))
        val loginWentToo = when (val removed = store.remove(config)) {
            is Outcome.Failure -> return removed
            is Outcome.Success -> removed.value
        }
        if (loginWentToo && auth is AuthRef.Oidc) {
            log.tryRecord(SecurityEvent(clock.now(), SecurityEventKind.IDENTITY_REMOVED, detail = auth.identity.value))
        }
        log.tryRecord(SecurityEvent(clock.now(), SecurityEventKind.CLUSTER_REMOVED, config.id, config.name))
        return Outcome.Success(Unit)
    }
}
