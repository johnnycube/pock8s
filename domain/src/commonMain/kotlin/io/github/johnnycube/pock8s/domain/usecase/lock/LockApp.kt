package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault

/**
 * Locks the app: on start, after the background timeout the user chose, on screen off. Sessions are closed first,
 * which cancels their scopes and wipes decrypted credentials from memory, then the vault forgets its key material. No
 * session opens again until [UnlockApp], not even in the moment between the two steps. M4 adds closing write windows
 * here.
 */
@Inject
class LockApp(
    private val sessions: ClusterSessions,
    private val vault: CredentialVault,
) {
    suspend operator fun invoke() {
        sessions.disposeAll()
        vault.lock()
    }
}
