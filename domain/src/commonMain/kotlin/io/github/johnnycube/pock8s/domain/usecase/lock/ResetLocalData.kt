package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Starts the app over from the database screen, when the local database cannot be opened (spec, "Persistence"): every
 * cluster, its credentials, its consents and the logs go. It reads nothing of what it removes, so it works on a damaged
 * file.
 *
 * First the vault, through [ResetVault]: write windows close, cluster sessions go, then the vault's key, file and client
 * keys. Then the database is moved aside, so the clusters are gone with it, and its key goes; the next open makes a new key
 * and an empty database. A process that ends in between leaves an empty vault beside the database that does not open, and
 * the screen offers the reset again.
 * A vault that is not reset stops it there, so no list goes while its credentials stay.
 *
 * The vault's reset locks the app; the unlock after it makes an empty vault, and the database opens empty.
 *
 * Not cancellable, for the reason [ResetVault] gives. A reset that fails is `ResetIncomplete`.
 */
@Inject
class ResetLocalData(
    private val resetVault: ResetVault,
    private val database: LocalDatabase,
) {
    suspend operator fun invoke(): Outcome<Unit> = withContext(NonCancellable) {
        val vault = resetVault()
        if (vault is Outcome.Failure) return@withContext vault
        // detekt: inside NonCancellable, so a cancellation here is the database's own, and the reset did not finish.
        @Suppress("SuspendFunSwallowedCancellation")
        try {
            database.moveAside()
            Outcome.Success(Unit)
        } catch (_: Exception) {
            Outcome.Failure(KubeFailure.ResetIncomplete)
        }
    }
}
