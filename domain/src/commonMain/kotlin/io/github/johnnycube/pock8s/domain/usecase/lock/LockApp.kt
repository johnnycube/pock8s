package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ConnectionPool
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Locks the app: on start, after the background timeout the user chose, on screen off. Sessions are closed first,
 * which cancels their calls, watches and log streams and drops their credentials; then the pooled connections are
 * closed, which the sessions leave open for the next session of the cluster; then the vault forgets its key material.
 * No session opens again until [UnlockApp], not even in the moment between the steps. The connections close and the
 * vault locks even when an earlier step throws or the lock is cancelled.
 */
@Inject
class LockApp(
    private val sessions: ClusterSessions,
    private val connections: ConnectionPool,
    private val vault: CredentialVault,
) {
    suspend operator fun invoke() {
        try {
            try {
                sessions.disposeAll()
            } finally {
                withContext(NonCancellable) { connections.closeAll() }
            }
        } finally {
            withContext(NonCancellable) { vault.lock() }
        }
    }
}
