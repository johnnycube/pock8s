package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.oidc.OidcIdentity
import io.github.johnnycube.kubekmp.auth.oidc.RefreshResult
import io.github.johnnycube.kubekmp.auth.oidc.TokenEndpoint
import io.github.johnnycube.kubekmp.core.Secret
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.port.TokenRefreshes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlin.coroutines.cancellation.CancellationException

/**
 * The app lock's hold on the OIDC refreshes (backlog M2-8), between the library's session registry and its token
 * endpoint and store, which are the only places a refresh shows from outside the library.
 *
 * A refresh is in flight from the moment it goes to the provider ([endpoint]) until its tokens are stored or cleared
 * ([settled], called by the token store), or until the provider's answer leaves nothing to store. The library runs a
 * refresh, its save and its clear under one mutex per identity, so at most one is in flight per identity key and the
 * next store call for that key is the one of this refresh. While stopped, the endpoint sends nothing and the store reads
 * nothing ([checkReadable]); a refresh already sent goes on and stores its tokens while the vault is still unlocked.
 */
internal class RefreshGate : TokenRefreshes {
    private data class State(val stopped: Boolean = false, val inFlight: Set<String> = emptySet())

    private val state = MutableStateFlow(State())

    /** False from [stop] until [resume]: an interactive login holds its code meanwhile. */
    val open: Flow<Boolean> = state.map { !it.stopped }.distinctUntilChanged()

    val isStopped: Boolean get() = state.value.stopped

    /** [delegate], refused while stopped and counted while in flight. */
    fun endpoint(delegate: TokenEndpoint): TokenEndpoint =
        TokenEndpoint { identity, refreshToken -> refresh(delegate, identity, refreshToken) }

    private suspend fun refresh(delegate: TokenEndpoint, identity: OidcIdentity, refreshToken: Secret): RefreshResult {
        val key = identity.key
        while (true) {
            val current = state.value
            // No cause: the library hands it to the cluster's request, and the vault is not locked yet. A refresh refused
            // here read its tokens just before the lock began; the library's cooldown keeps the next one for 10 s.
            if (current.stopped) return RefreshResult.TransientFailure(null)
            if (state.compareAndSet(current, current.copy(inFlight = current.inFlight + key))) break
        }
        // detekt: the cancellation goes on, once the refresh no longer counts as in flight.
        @Suppress("SuspendFunSwallowedCancellation")
        val result = try {
            delegate.refresh(identity, refreshToken)
        } catch (error: Throwable) {
            settled(key)
            throw error
        }
        // Exhaustive on purpose: a new kind of answer must say whether a store call follows it.
        val storeFollows = when (result) {
            is RefreshResult.Success -> true // the library saves the new tokens, or a needs-re-authentication marker
            is RefreshResult.InvalidGrant -> true // the library clears the session
            is RefreshResult.TransientFailure -> false
        }
        if (!storeFollows) settled(key)
        return result
    }

    /** The token store wrote or cleared [identityKey]: a refresh of that key in flight has landed, if there was one. */
    fun settled(identityKey: String) = state.update { it.copy(inFlight = it.inFlight - identityKey) }

    /** Throws while stopped, as a locked vault does, so no token is handed out after the lock began. */
    fun checkReadable() {
        if (state.value.stopped) throw KubeFailureException(KubeFailure.VaultLocked)
    }

    override fun stop() = state.update { it.copy(stopped = true) }

    override suspend fun awaitInFlight() {
        // detekt: the cancellation goes on, once nothing counts as in flight any more.
        @Suppress("SuspendFunSwallowedCancellation")
        try {
            state.first { it.inFlight.isEmpty() }
        } catch (cancellation: CancellationException) {
            abandon()
            throw cancellation
        }
    }

    /** The next lock must not wait for them again, nor for one whose answer the library dropped. */
    override fun abandon() = state.update { it.copy(inFlight = emptySet()) }

    override fun resume() = state.update { it.copy(stopped = false) }
}
