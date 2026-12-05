package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.CredentialVault

/**
 * Unlocks the app. Unlocking means the vault key was used through the platform prompt, so the lock screen and the
 * vault can never disagree about whether the user authenticated.
 */
@Inject
class UnlockApp(private val vault: CredentialVault) {
    suspend operator fun invoke(): Outcome<Unit> = vault.unlock()
}
