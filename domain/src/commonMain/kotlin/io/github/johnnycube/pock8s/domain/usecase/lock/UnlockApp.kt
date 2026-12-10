package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.TokenRefreshes

/**
 * Unlocks the app. Unlocking means the vault key was used through the platform prompt, so the lock screen and the
 * vault can never disagree about whether the user authenticated. Only then may sessions open again; resuming them
 * tells every screen that waited behind the lock to open its session, so nothing needs a retry after an unlock.
 * OIDC refreshes, which [LockApp] stopped, may start again first, so the sessions that open find their logins.
 */
@Inject
class UnlockApp(
    private val vault: CredentialVault,
    private val sessions: ClusterSessions,
    private val refreshes: TokenRefreshes,
) {
    suspend operator fun invoke(): Outcome<Unit> = vault.unlock().also {
        if (it is Outcome.Success) {
            refreshes.resume()
            sessions.resume()
        }
    }
}
