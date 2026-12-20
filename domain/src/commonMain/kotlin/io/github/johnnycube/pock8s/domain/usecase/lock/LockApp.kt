package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ConnectionPool
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.TokenRefreshes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Locks the app: on start, after the background timeout the user chose, on screen off. Every port-forward stops first,
 * on every cluster: a forward lets other apps reach a pod with the user's credentials, which a locked app must not
 * allow (spec, "Port-forward"), and it says "locked" rather than "the session closed". Sessions are closed next,
 * which cancels their calls, watches and log streams and drops their credentials; then the pooled connections are
 * closed, which the sessions leave open for the next session of the cluster; then the vault forgets its key material.
 * No session opens again until [UnlockApp], not even in the moment between the steps. The connections close and the
 * vault locks even when an earlier step throws or the lock is cancelled. The write window learns of the lock and of its
 * deadline first, so a running forward's tickets stop holding ([io.github.johnnycube.pock8s.domain.guard.WriteTicket.sessionHolds]).
 *
 * OIDC refreshes stop before all of that, so none starts after the lock began; one already sent may have spent a
 * rotating refresh token at the provider, and the vault waits up to [REFRESH_WAIT] for it to store the new one
 * (backlog M2-8). Only the vault's step waits: the screen, the windows, the forwards, the sessions and the connections
 * are closed by then. A refresh that takes longer is abandoned, as is every refresh when the lock is cancelled.
 *
 * A lock for a screen that turned off or a device that locked does not wait ([invoke] with `waitForRefreshes = false`),
 * and [stopWaiting] cuts a wait that already runs: the device may suspend right after the screen goes off, and the
 * wait's timer does not count deep sleep, so the vault's key would stay in memory while the device sleeps. A refresh
 * cut short this way cannot store its token into the locked vault; the library keeps it in memory and stores it at the
 * first request after the unlock, as long as the process lives.
 */
@Inject
class LockApp(
    private val sessions: ClusterSessions,
    private val connections: ConnectionPool,
    private val vault: CredentialVault,
    private val forwards: PortForwards,
    /** The app's one window: its lock generation moves here, so no connection of a forward is accepted after the lock. */
    private val window: WriteWindow,
    private val refreshes: TokenRefreshes,
) {
    suspend operator fun invoke(waitForRefreshes: Boolean = true) {
        begin()
        // Before the forwards stop: a connection accepted in the instant between the lock and a listener's close is refused
        // by its ticket (`WriteTicket.sessionHolds`).
        window.locked()
        forwards.stopAll(PortForwardStopReason.LOCKED)
        try {
            try {
                sessions.disposeAll()
            } finally {
                withContext(NonCancellable) { connections.closeAll() }
            }
        } finally {
            try {
                // detekt: a cancelled lock does not wait, on purpose, and the vault locks below in every case.
                @Suppress("SuspendFunInFinallySection")
                if (waitForRefreshes) awaitRefreshes() else refreshes.abandon()
            } finally {
                withContext(NonCancellable) { vault.lock() }
            }
        }
    }

    /** Cancellable, unlike the steps around it: a cancelled lock does not wait. A failure to wait only costs the rotated token. */
    private suspend fun awaitRefreshes() {
        try {
            withTimeoutOrNull(REFRESH_WAIT) { refreshes.awaitInFlight() }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The vault locks below in every case.
        }
    }

    /**
     * The lock began: from now on no OIDC refresh starts. [invoke] begins with it; the app lock also calls it in the
     * frame its lock screen appears, because its cleanup may first wait for the one of an earlier lock.
     */
    fun begin() = refreshes.stop()

    /** The screen went off or the device locked: a lock still waiting for refreshes locks the vault now. */
    fun stopWaiting() = refreshes.abandon()

    /**
     * The app went to the background and locks at [deadline] unless it comes back first; null when it came back, when a
     * login holds the lock off, or when it locked. Forwards stop at the deadline even if the lock runs late
     * (`PortForwards.lockDueAt`), so a forward never outlives the lock, which is all that bounds one confirmed in a write
     * window once it listens.
     */
    fun dueAt(deadline: ComparableTimeMark?) {
        window.lockDueAt(deadline)
        forwards.lockDueAt(deadline)
    }

    companion object {
        /**
         * How long the vault waits for refreshes in flight. A refresh is one request to the token endpoint on a connection
         * that is open or opening, well under a second on a working mobile link; 3 s leave room for a slow one. Longer
         * buys little: Android cuts the network of an app a few seconds after it leaves the screen, and a refresh that
         * has not answered by then hangs until the library's 30 s timeout. And an unlock waits for the lock to finish,
         * so this is also the most a refresh in flight can delay the next prompt.
         */
        val REFRESH_WAIT: Duration = 3.seconds
    }
}
