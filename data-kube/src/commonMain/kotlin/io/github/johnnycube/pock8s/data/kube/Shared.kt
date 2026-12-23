package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/**
 * One upstream per distinct argument set within a session (flow contract of the cluster ports). Two screens that show
 * the same list share one watch; the watch stops five seconds after the last collector left, which covers a rotation
 * or a quick back and forth without a relist. A stopped upstream takes its entry with it: a key holds a list's keep set
 * too, so entries of every descriptor version a session saw would otherwise stay for its lifetime (A2 re-review, item 7).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SharedFlows<K : Any, T>(private val scope: CoroutineScope) {
    /** A key's shared flow and the round of its upstream: a restart starts a new round under the same sharing. */
    private class Entry<T>(val round: MutableStateFlow<Int>, val shared: SharedFlow<Stamped<T>>)

    private class Stamped<T>(val round: Int, val value: T)

    private val flows = MutableStateFlow<Map<K, Lazy<Entry<T>>>>(emptyMap())

    /** The keys with an entry; for tests. */
    internal val keys: Set<K> get() = flows.value.keys

    /** The last value of every upstream that runs or ran and kept its entry: what the session holds without asking. */
    fun latest(): List<T> = flows.value.values
        .filter { it.isInitialized() }
        .flatMap { entry -> entry.value.shared.replayCache.map { it.value } }

    /**
     * The shared upstream of [key]. One whose last value is [stale] is started anew when a screen collects it again, as
     * its Retry does, even within the five seconds the upstream still runs: a failure that waits for the user (a list
     * that cannot be watched after a 4xx, a detail whose group was briefly missing) is asked again (review F1, F2). The
     * new upstream runs under the same sharing, so every screen on the key leaves the failure, not only the one that
     * came (review N2); the one that came does not see the failure replayed.
     */
    fun get(key: K, stale: (T) -> Boolean = { false }, upstream: () -> Flow<T>): Flow<T> {
        lateinit var candidate: Lazy<Entry<T>>
        val forget = { flows.update { current -> if (current[key] === candidate) current - key else current } }
        candidate = lazy {
            val round = MutableStateFlow(0)
            val shared = round
                .flatMapLatest { number ->
                    // An upstream that ends by itself takes its entry with it; one replaced by a new round does not.
                    upstream().map { Stamped(number, it) }.onCompletion { cause -> if (cause == null) forget() }
                }
                .onCompletion { forget() }
                .shareIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS, 0), replay = 1)
            Entry(round, shared)
        }
        flows.update { current -> if (key in current) current else current + (key to candidate) }
        val entry = flows.value.getValue(key).value
        val last = entry.shared.replayCache.lastOrNull()
        // Only a stale value of the current round restarts: two screens that come at once start one new round.
        if (last != null && stale(last.value)) entry.round.compareAndSet(last.round, last.round + 1)
        val from = entry.round.value
        return entry.shared.filter { it.round >= from }.map { it.value }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/**
 * The session's client, opened on first use. Credentials are read from the vault only when the first request needs
 * them, so a failure to read them (a locked vault, a key invalidated by a removed screen lock) reaches the screen as a
 * typed state instead of a session that could not be created. A failed open is not remembered: the next use tries
 * again.
 */
internal class ClientHolder(private val open: suspend () -> KubeClient) {
    private val mutex = Mutex()

    @Volatile
    private var client: KubeClient? = null

    private val closedState = MutableStateFlow(false)

    /** True once [close] ran. A wait on the session's own state, which stops changing then, ends on it. */
    val closed: StateFlow<Boolean> = closedState.asStateFlow()

    /** Throws [KubeFailureException] when the client cannot be opened or the session is closed. */
    suspend fun get(): KubeClient = mutex.withLock {
        if (closed.value) throw KubeFailureException(KubeFailure.SessionClosed)
        client ?: open().also { opened ->
            // close() may have run while the credentials were read; the new client must not outlive the session.
            if (closed.value) {
                opened.close()
                throw KubeFailureException(KubeFailure.SessionClosed)
            }
            client = opened
        }
    }

    /** Closes the client. Calls in flight fail and later calls report [KubeFailure.SessionClosed]. */
    fun close() {
        closedState.value = true
        val current = client
        client = null
        current?.close()
    }
}
