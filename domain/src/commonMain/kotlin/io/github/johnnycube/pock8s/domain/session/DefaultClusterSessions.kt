package io.github.johnnycube.pock8s.domain.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SessionLru
import io.github.johnnycube.pock8s.domain.model.SessionPolicy
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * The domain's [ClusterSessions]: LRU of live sessions with idle eviction, and the gate every session passes before
 * any credential is used. The gate lives here, not in the shell, so no path can open a session that skips it:
 *
 * 0. nothing opens between a lock ([disposeAll]) and the next unlock ([resume]): observers reopen what a lock closed
 *    as soon as they may, and the lock closes the sessions before it locks the vault,
 * 1. the cluster exists and its credential type is supported in this version,
 * 2. the vault is unlocked when the cluster sends credentials,
 * 3. an OIDC identity has this server on its allow-list (consent per new server),
 * 4. the platform lets the app reach the server: a cluster on the local network fails with `LocalNetworkDenied`
 *    before anything connects while Android 17 blocks it ([CheckLocalNetwork]). The demo cluster has no server, so no name
 *    is looked up for it, whatever server its row names,
 * 5. verified TLS has a CA pin. Nothing here pins one (a server is trusted only on the trust screen): a cluster without
 *    a pin fails with `TlsUntrusted(notPinnedYet = true)` before anything connects, and its screens open "First
 *    connection", where the user compares the fingerprint and pins it.
 *
 * Idle eviction runs whenever a session is opened. The most recent session is never idled out, and lock disposes all,
 * so no timer is needed. Bind it in `AppGraph` with `@Binds`.
 */
@SingleIn(AppScope::class)
@Inject
class DefaultClusterSessions(
    private val factory: ClusterSessionFactory,
    private val clusters: ClusterRepository,
    private val consent: IdentityConsentStore,
    private val vault: CredentialVault,
    private val timeSource: TimeSource.WithComparableMarks,
    private val checkLocalNetwork: CheckLocalNetwork,
    private val policy: SessionPolicy = SessionPolicy.Default,
) : ClusterSessions {
    /** Whether every session is made by [factory]; for the app's graph test. */
    fun createsThrough(factory: ClusterSessionFactory): Boolean = this.factory === factory

    private val mutex = Mutex()
    private val sessions = mutableMapOf<ClusterId, ManagedClusterSession>()
    private var lru = SessionLru()

    /** Written under [mutex]; read without it by [glance], which must not wait for an [open]. */
    @Volatile
    private var suspended = false

    /** The sessions of the glances that are reading right now. They are in no LRU; whoever closes sessions closes these too. */
    private val glances = MutableStateFlow<List<ManagedClusterSession>>(emptyList())

    /** How often each cluster's sessions were closed by a lock, a renewal, a removal or an eviction. See [glance]. */
    private val closings = MutableStateFlow<Map<ClusterId, Long>>(emptyMap())

    private val mutableLive = MutableStateFlow<List<ClusterSession>>(emptyList())
    private val mutableCurrent = MutableStateFlow<ClusterSession?>(null)
    override val live: StateFlow<List<ClusterSession>> = mutableLive.asStateFlow()
    override val current: StateFlow<ClusterSession?> = mutableCurrent.asStateFlow()

    private val mutableRevisions = MutableStateFlow(SessionRevisions())
    override val revisions: StateFlow<SessionRevisions> = mutableRevisions.asStateFlow()

    /**
     * The gate runs outside [mutex], because it may look up the cluster's host name ([CheckLocalNetwork]) and a resolver on
     * a bad network answers late: a lock must close the sessions and lock the vault at once, and another cluster must open
     * meanwhile. What the gate found is judged again under the mutex, without the lookup: a lock, a
     * withdrawn consent or a removed cluster in between counts, and a cluster that was changed goes through the gate anew.
     */
    override suspend fun open(id: ClusterId): Outcome<ClusterSession> {
        mutex.withLock {
            if (suspended) return Outcome.Failure(KubeFailure.VaultLocked)
            val now = timeSource.markNow()
            close(lru.evictions(policy, now).filter { it != id })
            val existing = reuse(id, now)
            publish()
            existing?.let { return Outcome.Success(it) }
        }
        while (true) {
            val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
            val gate = admit(config)
            if (gate is Outcome.Failure) return gate
            mutex.withLock { opened(config) }?.let { return it }
        }
    }

    /** The session of [config], which passed the gate; null when the cluster is no longer as the gate saw it. Under [mutex]. */
    private suspend fun opened(config: ClusterConfig): Outcome<ClusterSession>? {
        val id = config.id
        if (suspended) return Outcome.Failure(KubeFailure.VaultLocked)
        val now = timeSource.markNow()
        // Another open of the same cluster may have been first.
        reuse(id, now)?.let { existing ->
            publish()
            return Outcome.Success(existing)
        }
        val current = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        if (current != config) return null
        val gate = admit(config, lookUp = false)
        if (gate is Outcome.Failure) return gate
        val session = try {
            factory.create(config)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return Outcome.Failure(KubeFailure.Unexpected(SESSION_NOT_CREATED))
        }
        sessions[id] = session
        lru = lru.touch(id, now)
        close(lru.evictions(policy, now))
        publish()
        return Outcome.Success(session)
    }

    private fun reuse(id: ClusterId, now: ComparableTimeMark): ClusterSession? =
        sessions[id]?.also { lru = lru.touch(id, now) }

    /**
     * Not under [mutex]: [open] holds it while it builds a session, and one cluster must not hold up the glance at
     * another. The gate is the same [admit].
     *
     * A session closed while [block] ran leaves it with requests that failed half way, so what it returns is no
     * answer: the glance returns `VaultLocked` when a lock closed it, else `SessionClosed`. This holds for a session
     * of the glance's own and for a live one it borrowed.
     */
    override suspend fun <T> glance(id: ClusterId, block: suspend (ClusterSession) -> T): Outcome<T> {
        if (suspended) return Outcome.Failure(KubeFailure.VaultLocked)
        val closed = closings.value[id]
        mutableLive.value.firstOrNull { it.clusterId == id }?.let { return answered(id, closed, block(it)) }
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        val admitted = when (val gate = admit(config)) {
            is Outcome.Failure -> return gate
            is Outcome.Success -> gate.value
        }
        val session = try {
            factory.create(admitted)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return Outcome.Failure(KubeFailure.Unexpected(SESSION_NOT_CREATED))
        }
        glances.update { it + session }
        try {
            // A lock that came in between has closed what it saw; this session it may have missed.
            if (suspended) return Outcome.Failure(KubeFailure.VaultLocked)
            return answered(id, closed, block(session))
        } finally {
            glances.update { it - session }
            session.close()
        }
    }

    private fun <T> answered(id: ClusterId, closedBefore: Long?, value: T): Outcome<T> = when {
        closings.value[id] == closedBefore -> Outcome.Success(value)
        suspended -> Outcome.Failure(KubeFailure.VaultLocked)
        else -> Outcome.Failure(KubeFailure.SessionClosed)
    }

    override suspend fun dispose(id: ClusterId) {
        mutex.withLock {
            close(listOf(id))
            publish()
        }
    }

    /** The revisions move before the sessions close, so an observer that sees its session gone knows why. */
    override suspend fun renew(ids: Collection<ClusterId>, resolved: Boolean) {
        mutex.withLock {
            mutableRevisions.update { it.renewed(ids, resolved) }
            close(ids)
            publish()
        }
    }

    override suspend fun disposeAll() {
        mutex.withLock {
            suspended = true
            mutableRevisions.update { it.renewedAll() }
            close(lru.ids + sessions.keys + glances.value.map { it.clusterId })
            publish()
        }
    }

    override suspend fun resume() {
        mutex.withLock {
            suspended = false
            mutableRevisions.update { it.renewedAll() }
        }
    }

    /** The gate. Without [lookUp] the local network is not checked: that may take a name lookup, and the caller did it. */
    private suspend fun admit(config: ClusterConfig, lookUp: Boolean = true): Outcome<ClusterConfig> {
        val auth = config.auth
        if (auth is AuthRef.Unsupported) return Outcome.Failure(KubeFailure.CredentialUnsupported(auth.reason))
        if (auth.sendsCredentials && vault.state.value == VaultState.Locked) return Outcome.Failure(KubeFailure.VaultLocked)
        if (auth is AuthRef.Oidc) {
            if (!covers(auth, config)) return consentRequired(auth, config)
        }
        if (lookUp && !config.id.isDemo) checkLocalNetwork(config.endpoint.origin)?.let { return Outcome.Failure(it) }
        // Not trusted yet: the user meets this server on the "First connection" screen, never in a read or an open.
        if (config.needsFirstPin) return Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true))
        return Outcome.Success(config)
    }

    private suspend fun covers(auth: AuthRef.Oidc, config: ClusterConfig): Boolean =
        consent.allowed(auth.identity).any { it.covers(config.endpoint) }

    private suspend fun consentRequired(auth: AuthRef.Oidc, config: ClusterConfig): Outcome.Failure {
        val others = clusters.observeAll().first().count { it.id != config.id && it.auth == auth }
        return Outcome.Failure(KubeFailure.ConsentRequired(auth.identity, config.endpoint.origin, others))
    }

    private val ClusterConfig.needsFirstPin: Boolean
        get() = (endpoint.tls as? TlsMode.Verified)?.let { it.pin == null } == true

    private fun close(ids: Collection<ClusterId>) {
        closings.update { counts -> counts + ids.toSet().associateWith { (counts[it] ?: 0L) + 1 } }
        for (id in ids.toSet()) {
            sessions.remove(id)?.close()
            lru = lru.remove(id)
        }
        // The glance that owns a session closes it again when its block ends; closing is idempotent.
        glances.value.filter { it.clusterId in ids }.forEach { it.close() }
    }

    private fun publish() {
        val ordered = lru.ids.mapNotNull { sessions[it] }
        mutableLive.value = ordered
        mutableCurrent.value = ordered.firstOrNull()
    }
}

/** A session whose client could not be built; a fixed text, as the exception's class is renamed by R8. */
private const val SESSION_NOT_CREATED = "The connection to the cluster could not be set up"
