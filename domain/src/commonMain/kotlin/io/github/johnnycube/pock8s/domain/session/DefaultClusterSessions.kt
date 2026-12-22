package io.github.johnnycube.pock8s.domain.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.guard.tryRecord
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.SessionLru
import io.github.johnnycube.pock8s.domain.model.SessionPolicy
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.cluster.explainedBy
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * The domain's [ClusterSessions]: LRU of live sessions with idle eviction, and the gate every session passes before
 * any credential is used. The gate lives here, not in the shell, so no path can open a session that skips it:
 *
 * 0. nothing opens between a lock ([disposeAll]) and the next unlock ([resume]): observers reopen what a lock closed
 *    as soon as they may, and the lock closes the sessions before it locks the vault,
 * 1. the cluster exists and its credential type is supported in this version,
 * 2. the vault is unlocked when the cluster sends credentials,
 * 3. an OIDC identity has this server on its allow-list (owner decision: consent per new server),
 * 4. the platform lets the app reach the server: a cluster on the local network fails with `LocalNetworkDenied`
 *    before anything connects while Android 17 blocks it ([CheckLocalNetwork]),
 * 5. verified TLS has a CA pin; on first use an unauthenticated probe pins it (trust on first use), so no token
 *    is sent before verification and pinning succeeded. Only [open] and a glance that asks for it pin a CA; any
 *    other glance fails with `TlsUntrusted` before the probe, so a read the user did not start pins nothing.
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
    private val probe: ConnectionProbe,
    private val log: SecurityLog,
    private val clock: Clock,
    private val timeSource: TimeSource.WithComparableMarks,
    private val checkLocalNetwork: CheckLocalNetwork,
    private val policy: SessionPolicy = SessionPolicy.Default,
) : ClusterSessions {
    private val mutex = Mutex()
    private val sessions = mutableMapOf<ClusterId, ManagedClusterSession>()
    private var lru = SessionLru()

    /** Written under [mutex]; read without it by [glance], which must not wait for an [open] that probes a server. */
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

    override suspend fun open(id: ClusterId): Outcome<ClusterSession> = mutex.withLock {
        if (suspended) return@withLock Outcome.Failure(KubeFailure.VaultLocked)
        val now = timeSource.markNow()
        close(lru.evictions(policy, now).filter { it != id })
        sessions[id]?.let { existing ->
            lru = lru.touch(id, now)
            publish()
            return@withLock Outcome.Success(existing)
        }
        val config = clusters.find(id) ?: return@withLock Outcome.Failure(KubeFailure.UnknownCluster(id))
        val admitted = when (val gate = admit(config)) {
            is Outcome.Failure -> return@withLock gate
            is Outcome.Success -> gate.value
        }
        val session = try {
            factory.create(admitted)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            return@withLock Outcome.Failure(KubeFailure.Unexpected("Session could not be created: ${failure::class.simpleName}"))
        }
        sessions[id] = session
        lru = lru.touch(id, now)
        close(lru.evictions(policy, now))
        publish()
        Outcome.Success(session)
    }

    /**
     * Not under [mutex]: [open] holds it while it probes a server for the first pin, which can take until the
     * connection times out, and one silent cluster must not hold up the glance at another. The gate is the same
     * [admit]; two admissions of one cluster at the same time pin the same CA twice, which changes nothing.
     *
     * A session closed while [block] ran leaves it with requests that failed half way, so what it returns is no
     * answer: the glance returns `VaultLocked` when a lock closed it, else `SessionClosed`. This holds for a session
     * of the glance's own and for a live one it borrowed.
     */
    override suspend fun <T> glance(id: ClusterId, pinFirstContact: Boolean, block: suspend (ClusterSession) -> T): Outcome<T> {
        if (suspended) return Outcome.Failure(KubeFailure.VaultLocked)
        val closed = closings.value[id]
        mutableLive.value.firstOrNull { it.clusterId == id }?.let { return answered(id, closed, block(it)) }
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        val admitted = when (val gate = admit(config, pinFirstContact)) {
            is Outcome.Failure -> return gate
            is Outcome.Success -> gate.value
        }
        val session = try {
            factory.create(admitted)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            return Outcome.Failure(KubeFailure.Unexpected("Session could not be created: ${failure::class.simpleName}"))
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
    override suspend fun renew(ids: Collection<ClusterId>) {
        mutex.withLock {
            mutableRevisions.update { it.renewed(ids) }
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

    private suspend fun admit(config: ClusterConfig, pinFirstContact: Boolean = true): Outcome<ClusterConfig> {
        val auth = config.auth
        if (auth is AuthRef.Unsupported) return Outcome.Failure(KubeFailure.CredentialUnsupported(auth.reason))
        if (auth.sendsCredentials && vault.state.value == VaultState.Locked) return Outcome.Failure(KubeFailure.VaultLocked)
        if (auth is AuthRef.Oidc) {
            if (!covers(auth, config)) return consentRequired(auth, config)
        }
        checkLocalNetwork(config.endpoint.origin)?.let { return Outcome.Failure(it) }
        // Not trusted yet: the user meets this server on the "First connection" screen, not in a read in the background.
        if (!pinFirstContact && config.needsFirstPin) return Outcome.Failure(KubeFailure.TlsUntrusted())
        return pinOnFirstUse(config)
    }

    private suspend fun covers(auth: AuthRef.Oidc, config: ClusterConfig): Boolean =
        consent.allowed(auth.identity).any { it.covers(config.endpoint) }

    private suspend fun consentRequired(auth: AuthRef.Oidc, config: ClusterConfig): Outcome.Failure {
        val others = clusters.observeAll().first().count { it.id != config.id && it.auth == auth }
        return Outcome.Failure(KubeFailure.ConsentRequired(auth.identity, config.endpoint.origin, others))
    }

    private suspend fun pinOnFirstUse(config: ClusterConfig): Outcome<ClusterConfig> {
        if (!config.needsFirstPin) return Outcome.Success(config)
        val result = when (val probed = probe.probe(config.endpoint)) {
            is Outcome.Failure -> return probed.explainedBy(checkLocalNetwork, config.endpoint.origin)
            is Outcome.Success -> probed.value
        }
        val fingerprint = result.caFingerprint ?: return Outcome.Success(config)
        val pinned = config.copy(endpoint = config.endpoint.withPin(fingerprint))
        // One step: a cancel half way must not leave a pin without its audit line, or a consent without its CA.
        return withContext(NonCancellable) {
            clusters.save(pinned)
            log.tryRecord(SecurityEvent(clock.now(), SecurityEventKind.CA_PINNED, config.id, fingerprint.display))
            val auth = config.auth
            if (auth is AuthRef.Oidc) {
                // A cluster that shares the login may have bound the consent to another CA: the user decides, not the first probe.
                if (!covers(auth, pinned)) return@withContext consentRequired(auth, pinned)
                consent.allow(auth.identity, ServerBinding(config.endpoint.origin, fingerprint))
            }
            Outcome.Success(pinned)
        }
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
