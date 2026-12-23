package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * A new cluster's parts kept together: its secrets in the vault, the identity it logs in with, that identity's consent and
 * its row. The vault and the database share no transaction, so a credential could stay with nothing to name or remove it:
 * [store] takes back what it wrote when the rest fails, [remove] takes all of them, and [removeLeftBehind] removes what a
 * process that ended in between, or a vault that could not be written a second time, left there.
 *
 * One for the app, which `@SingleIn` makes it: the import, the removal and the sweep must hold the same lock, or a sweep
 * between an import's parts deletes the credential of a cluster whose row comes a moment later (`ClusterStoreWiringTest`).
 */
@Inject
@SingleIn(AppScope::class)
class ClusterStore(
    private val clusters: ClusterRepository,
    private val identities: IdentityRepository,
    private val consent: IdentityConsentStore,
    private val vault: CredentialVault,
) {
    /** The identity a new OIDC cluster logs in with, and the server it is allowed for. */
    sealed interface Login {
        val binding: ServerBinding

        /** Made for this cluster, and goes with it when the cluster cannot be stored. */
        class New(val identity: OidcIdentity, override val binding: ServerBinding) : Login

        /** Other clusters use it already: only the consent is this cluster's. */
        class Shared(val identity: IdentityId, override val binding: ServerBinding) : Login
    }

    private val mutex = Mutex()

    /** Whether everything goes to these; for the app's graph test. */
    fun keeps(clusters: ClusterRepository, identities: IdentityRepository, vault: CredentialVault): Boolean =
        this.clusters === clusters && this.identities === identities && this.vault === vault

    /**
     * Stores [cluster] whole or not at all, also for a caller that is cancelled meanwhile: first [secrets], then [login],
     * then the row, so a row never stands without its credential. A shared login must still be there, as its last cluster may
     * have been removed since the caller looked. An exception is a failure without its text, which may quote the row.
     */
    suspend fun store(cluster: ClusterConfig, secrets: Map<VaultRef, VaultSecret>, login: Login? = null): Outcome<Unit> =
        withContext(NonCancellable) {
            mutex.withLock {
                // Read before anything is written: what is not known cannot be given back.
                val bindingBefore = when (val before = bindingBefore(login)) {
                    is Outcome.Failure -> return@withLock before
                    is Outcome.Success -> before.value
                }
                var whole = false
                try {
                    val put = putAll(secrets)
                    if (put is Outcome.Success) {
                        login?.let { save(it, bindingBefore) }
                        clusters.save(cluster)
                        whole = true
                    }
                    put
                } catch (cancellation: CancellationException) {
                    // Inside NonCancellable, so a store's own. It goes on once this is taken back.
                    throw cancellation
                } catch (failure: Exception) {
                    failed(failure)
                } finally {
                    // detekt: all of this runs inside NonCancellable, so a cancelled caller does not keep it from suspending.
                    @Suppress("SuspendFunInFinallySection")
                    if (!whole) takeBack(cluster, secrets.keys, login, bindingBefore)
                }
            }
        }

    private suspend fun putAll(secrets: Map<VaultRef, VaultSecret>): Outcome<Unit> {
        for ((ref, secret) in secrets) {
            val put = vault.put(ref, secret)
            if (put is Outcome.Failure) return put
        }
        return Outcome.Success(Unit)
    }

    private fun failed(cause: Exception) = Outcome.Failure(KubeFailure.Unexpected("Import failed: ${cause::class.simpleName}"))

    private suspend fun save(login: Login, bindingBefore: ServerBinding?) {
        when (login) {
            is Login.New -> {
                identities.save(login.identity)
                consent.allow(login.identity.id, login.binding)
            }
            // A consent the login has for this server stays as it is: it may be bound to a CA, and the new one is not yet.
            is Login.Shared -> if (bindingBefore == null) consent.allow(login.identity, login.binding)
        }
    }

    /** The consent a shared login already has for the server; a failure when the login is gone or that cannot be read. */
    private suspend fun bindingBefore(login: Login?): Outcome<ServerBinding?> = try {
        when {
            login !is Login.Shared -> Outcome.Success(null)
            identities.find(login.identity) == null -> Outcome.Failure(KubeFailure.Unexpected("The shared login is gone"))
            else -> Outcome.Success(consent.allowed(login.identity).firstOrNull { it.origin == login.binding.origin })
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        failed(failure)
    }

    /**
     * The rows first, the cluster's before its identity's, and the secrets only once there is no row: the save may have
     * failed after it wrote, and a row keeps its credential. Where that cannot be told, the rest stays as it is, and what no
     * row names goes with the next [removeLeftBehind]. What ended the save goes on as it was.
     */
    private suspend fun takeBack(cluster: ClusterConfig, secrets: Set<VaultRef>, login: Login?, bindingBefore: ServerBinding?) {
        if (!isGone({ clusters.remove(cluster.id) }, { clusters.find(cluster.id) })) return
        when (login) {
            is Login.New -> {
                if (!removeIdentity(login.identity.id)) return
            }
            is Login.Shared -> if (bindingBefore == null) quietly { consent.revoke(login.identity, login.binding.origin) }
            null -> Unit
        }
        secrets.forEach { quietly { vault.delete(it) } }
    }

    /** Removes a row. A database that refuses that, being full, may still say that there is none. An error counts as no answer. */
    // detekt: called inside NonCancellable only, so a cancellation here is the database's own and is no answer either.
    @Suppress("SuspendFunSwallowedCancellation")
    private suspend fun isGone(remove: suspend () -> Unit, find: suspend () -> Any?): Boolean = try {
        remove()
        true
    } catch (_: Throwable) {
        try {
            find() == null
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Takes [cluster]'s row, its consent, its secrets, and its login when no other cluster uses it or names it in its row's
     * identity column: whether one does is read here, under the lock, because an import may have shared the login a moment ago. The consent goes first, as a server
     * nobody uses must not stay allowed, and then the rows before the secrets, as in [takeBack]. What fails after the
     * cluster's row goes with the next [removeLeftBehind]. Returns whether the login went too.
     */
    suspend fun remove(cluster: ClusterConfig): Outcome<Boolean> = withContext(NonCancellable) {
        mutex.withLock {
            try {
                val auth = cluster.auth
                val users = clusters.observeAll().first().filter { it.id != cluster.id && it.auth == auth }
                if (auth is AuthRef.Oidc && users.none { it.endpoint.origin == cluster.endpoint.origin }) {
                    consent.revoke(auth.identity, cluster.endpoint.origin)
                }
                // From the column too, as the sweep counts: a row read as an unsupported login still keeps its identity.
                val named = if (auth is AuthRef.Oidc) clusters.clustersNaming(auth.identity) - cluster.id else emptySet()
                clusters.remove(cluster.id)
                (auth.vaultRefs + VaultRef.allOf(cluster.id)).forEach { quietly { vault.delete(it) } }
                val last = auth is AuthRef.Oidc && users.isEmpty() && named.isEmpty() && removeIdentity(auth.identity)
                if (last) VaultRef.allOf(auth.identity).forEach { quietly { vault.delete(it) } }
                Outcome.Success(last)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                Outcome.Failure(KubeFailure.Unexpected("Removal failed: ${failure::class.simpleName}"))
            }
        }
    }

    /**
     * Removes the identities no cluster names, which a process that ended just before the cluster's row leaves, and the vault's
     * entries whose cluster or identity is not stored. Run after every unlock. Both tables are read before anything goes, and
     * a failure, of the database above all, deletes nothing: the next unlock tries again. A login and a refresh take no lock.
     * They work for an identity that a cluster names; tokens that come for one that has gone go with the next sweep.
     */
    suspend fun removeLeftBehind() = mutex.withLock {
        // Not cancelled half way: a cancelled removal would be read as a row that stays.
        withContext(NonCancellable) {
            quietly {
                val stored = clusters.observeAll().first()
                val logins = identities.observeAll().first().map { it.id }
                // From the column, not the decoded rows: a row read as an unsupported login still keeps its identity.
                val named = clusters.namedIdentities() + stored.mapNotNull { (it.auth as? AuthRef.Oidc)?.identity }
                // One that cannot be removed keeps its secrets: a later import may share it.
                val kept = named + logins.filterNot { it in named || removeIdentity(it) }
                val used = buildSet {
                    stored.forEach { addAll(it.auth.vaultRefs + VaultRef.allOf(it.id)) }
                    kept.forEach { addAll(VaultRef.allOf(it)) }
                }
                vault.refs().filter { it.hasOwner && it !in used }.forEach { quietly { vault.delete(it) } }
            }
        }
    }

    /** Whether the identity's row is gone, with its consent. */
    private suspend fun removeIdentity(id: IdentityId): Boolean {
        quietly { consent.removeAll(id) }
        return isGone({ identities.remove(id) }, { identities.find(id) })
    }

    // detekt: ensureActive() throws the caller's cancellation again, before anything else.
    @Suppress("SuspendFunSwallowedCancellation")
    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // What is left behind goes with the next unlock's removeLeftBehind. Only the caller's own end goes on.
            currentCoroutineContext().ensureActive()
        }
    }
}
