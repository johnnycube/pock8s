package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Starts the vault over, from the lock screen, when it can no longer be opened: the key is lost, the file is damaged, or
 * the Keystore keeps failing. Every write window closes and every cluster session goes first, so nothing holds a
 * credential of the old vault; then the vault deletes its key, its file and its client keys (`CredentialVault.reset`).
 *
 * The clusters stay (spec, "Security model"): they keep their names, CA pins and consents and ask for their credential
 * again. The sweep after the next unlock (`ClusterStore.removeLeftBehind`) has nothing left to take.
 *
 * Not cancellable: whoever asked for it (a screen that rotates, a lock that comes) may go away, and a reset cut off
 * between its steps would leave sessions of a vault that is gone. A reset that fails is `ResetIncomplete`, and the lock screen
 * offers it again with its own words.
 */
@Inject
class ResetVault(
    private val sessions: ClusterSessions,
    private val writeWindow: WriteWindow,
    private val vault: CredentialVault,
) {
    suspend operator fun invoke(): Outcome<Unit> = withContext(NonCancellable) {
        writeWindow.closeAll()
        // detekt: inside NonCancellable, so a cancellation here is a step's own, and the reset did not finish.
        @Suppress("SuspendFunSwallowedCancellation")
        try {
            sessions.disposeAll()
            vault.reset()
            Outcome.Success(Unit)
        } catch (_: Exception) {
            Outcome.Failure(KubeFailure.ResetIncomplete)
        }
    }
}
