package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.OidcLogin

/** Interactive OIDC login for an identity, after a `LoginRequired` failure or for a newly imported identity. */
@Inject
class LoginIdentity(
    private val identities: IdentityRepository,
    private val vault: CredentialVault,
    private val oidc: OidcLogin,
) {
    suspend operator fun invoke(id: IdentityId): Outcome<Unit> {
        val identity = identities.find(id) ?: return Outcome.Failure(KubeFailure.Unexpected("Unknown identity"))
        // Tokens go straight into the vault, so there is no point in a login the vault cannot store.
        if (vault.state.value == VaultState.Locked) return Outcome.Failure(KubeFailure.VaultLocked)
        return oidc.login(identity)
    }
}
