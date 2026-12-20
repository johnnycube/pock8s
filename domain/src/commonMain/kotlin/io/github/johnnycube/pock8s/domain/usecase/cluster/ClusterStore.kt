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
 * [store] takes back what it wrote when the rest fails, and [removeLeftBehind] removes what a process that ended in between,
 * or a vault that could not be written a second time, left there.
 *
 * One for the app, which `@SingleIn` makes it: the import and the sweep must hold the same lock, or a sweep between an
 * import's parts deletes the credential of a cluster whose row comes a moment later (`ClusterStoreWiringTest`).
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
     * then the row, so a row never stands without its credential. An exception is a failure without its text, which may
     * quote the row.
     */
    suspend fun store(cluster: ClusterConfig, secrets: Map<VaultRef, VaultSecret>, login: Login? = null): Outcome<Unit> =
        withContext(NonCancellable) {
            mutex.withLock {
                var whole = false
                var bindingBefore: ServerBinding? = null
                try {
                    if (login is Login.Shared) bindingBefore = bindingOf(login)
                    val put = putAll(secrets)
                    if (put is Outcome.Success) {
                        login?.let { save(it) }
                        clusters.save(cluster)
                        whole = true
                    }
                    put
                } catch (cancellation: CancellationException) {
                    // Inside NonCancellable, so a store's own. It goes on once this is taken back.
                    throw cancellation
                } catch (failure: Exception) {
                    Outcome.Failure(KubeFailure.Unexpected("Import failed: ${failure::class.simpleName}"))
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

    private suspend fun save(login: Login) {
        when (login) {
            is Login.New -> {
                identities.save(login.identity)
                consent.allow(login.identity.id, login.binding)
            }
            is Login.Shared -> consent.allow(login.identity, login.binding)
        }
    }

    private suspend fun bindingOf(login: Login.Shared): ServerBinding? =
        consent.allowed(login.identity).firstOrNull { it.origin == login.binding.origin }

    /**
     * The rows first, the cluster's before its identity's, and the secrets only once there is no row: the save may have
     * failed after it wrote, and a row keeps its credential. Where that cannot be told, the rest stays as it is, and what no
     * row names goes with the next [removeLeftBehind]. What ended the save goes on as it was.
     */
    private suspend fun takeBack(cluster: ClusterConfig, secrets: Set<VaultRef>, login: Login?, bindingBefore: ServerBinding?) {
        if (!isGone({ clusters.remove(cluster.id) }, { clusters.find(cluster.id) })) return
        when (login) {
            is Login.New -> {
                val id = login.identity.id
                quietly { consent.removeAll(id) }
                if (!isGone({ identities.remove(id) }, { identities.find(id) })) return
            }
            is Login.Shared -> quietly {
                if (bindingBefore ==
                    null
                ) {
                    consent.revoke(login.identity, login.binding.origin)
                } else {
                    consent.allow(login.identity, bindingBefore)
                }
            }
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
     * Deletes the vault's entries whose cluster or identity is not stored. Run after every unlock. A failure, of the
     * database above all, deletes nothing: the next unlock tries again. A login and a refresh need no lock here, as they
     * store tokens only for an identity that has its row.
     */
    suspend fun removeLeftBehind() = mutex.withLock {
        quietly {
            val entries = vault.refs().filter(VaultRef::hasOwner)
            if (entries.isEmpty()) return@quietly
            val used = usedRefs()
            entries.filterNot { it in used }.forEach { quietly { vault.delete(it) } }
        }
    }

    /** By owner, not only by what a row names now: an identity without tokens may be getting them from a login. */
    private suspend fun usedRefs(): Set<VaultRef> {
        val stored = clusters.observeAll().first()
        val logins = identities.observeAll().first()
        return buildSet {
            stored.forEach { cluster ->
                addAll(cluster.auth.vaultRefs)
                addAll(VaultRef.allOf(cluster.id))
                (cluster.auth as? AuthRef.Oidc)?.let { addAll(VaultRef.allOf(it.identity)) }
            }
            logins.forEach { addAll(VaultRef.allOf(it.id)) }
        }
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
