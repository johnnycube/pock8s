package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the vault is locked. Screens that hold secrets in memory while the user works (a pasted kubeconfig, a typed
 * token) drop them when it locks, because their ViewModels outlive the lock screen.
 */
@Inject
class ObserveVaultState(private val vault: CredentialVault) {
    operator fun invoke(): StateFlow<VaultState> = vault.state
}
