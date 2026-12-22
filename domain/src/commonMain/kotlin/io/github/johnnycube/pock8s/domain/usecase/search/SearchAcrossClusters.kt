package io.github.johnnycube.pock8s.domain.usecase.search

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNames
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NameCut
import io.github.johnnycube.pock8s.domain.model.NamePage
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SearchPolicy
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.NameIndexPort
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * The names of every cluster for the palette's search across clusters (backlog M7-2, owner decision D2). Emits the
 * whole list, one [ClusterNames] per cluster in a fixed order, each time a cluster moves on; it completes when every
 * cluster has answered or was given up. The text is matched afterwards ([io.github.johnnycube.pock8s.domain.model.ClusterHits]),
 * so a new keystroke costs no request: collect this once per search, not once per query.
 *
 * Order and cost:
 * 1. the names the lists of the live sessions hold already ([NameIndexPort.cached]), without a request, and the names
 *    a search read less than [SearchPolicy.keepNames] ago from a session that was not renewed or locked since;
 * 2. the clusters with a live session, at the same time: their session is borrowed, none is opened. Their answer is
 *    merged with their cached names, so a name a list holds beyond the page is still found;
 * 3. the other clusters, **one at a time**, each through `ClusterSessions.glance`, starting at once and not after the
 *    live ones: a glance takes no live slot, evicts and reorders nothing, and is closed when its cluster is read. A
 *    search therefore never holds more than one session beyond the `SessionPolicy.maxLive` live ones.
 *
 * It never asks the user anything. A cluster that needs a login, a consent or a review of its server, or a locked
 * vault, ends as [ClusterNames.Failed] with that failure, and the palette offers the way out as a row; nothing here
 * can open a login or a browser, because nothing here can reach one: the only door to a cluster is `glance`, which
 * fails before a credential is used. It never pins a CA either: a cluster with verified TLS and no pin yet ends as
 * `TlsUntrusted` before any glance, and the glance itself refuses a first-contact pin, so the user meets a new server
 * on the "First connection" screen, from a tap, and not in a search from whatever network the phone is on.
 *
 * Bounds come from [SearchPolicy]: `/version` within its reach timeout, then one page of names per kind. A kind refused
 * cluster-wide is read once more in the namespace the user last looked at in that cluster, as Home does; a live
 * session's `AccessCache` that already holds the denial saves the request that would be refused.
 */
@Inject
class SearchAcrossClusters(
    private val sessions: ClusterSessions,
    private val clusters: ClusterRepository,
    private val navigation: NavigationStateStore,
    private val timeSource: TimeSource.WithComparableMarks,
    private val policy: SearchPolicy = SearchPolicy.Default,
) {
    val kinds: List<GroupKind> get() = policy.kinds

    private class Kept(val names: ClusterNames.Ready, val at: ComparableTimeMark, val revision: Long)

    /** The last answer per cluster, for the next search within [SearchPolicy.keepNames]. */
    private val kept = MutableStateFlow<Map<ClusterId, Kept>>(emptyMap())

    operator fun invoke(): Flow<List<ClusterNames>> = channelFlow {
        val configs = clusters.observeAll().first()
        val known = configs.map { it.id }.toSet()
        val live = sessions.live.value.filter { it.clusterId in known }
        val liveIds = live.map { it.clusterId }
        val order = liveIds + configs.map { it.id }.filter { it !in liveIds }
        val wanted = policy.kinds.toSet()
        val fresh = order.mapNotNull { id -> keptNames(id)?.let { id to it } }.toMap()
        val state = order.associateWith<ClusterId, ClusterNames> { id ->
            fresh[id] ?: live.firstOrNull { it.clusterId == id }?.let { ClusterNames.Searching(id, it.names.cached(wanted)) }
                ?: ClusterNames.Waiting(id)
        }.toMutableMap()
        val lock = Mutex()

        suspend fun publish(id: ClusterId, names: ClusterNames) = lock.withLock {
            state[id] = names
            send(order.map { state.getValue(it) })
        }

        send(order.map { state.getValue(it) })
        for (id in liveIds.filter { it !in fresh }) launch { publish(id, withCached(read(id))) }
        launch {
            for (id in order.filter { it !in liveIds && it !in fresh }) {
                publish(id, ClusterNames.Searching(id))
                publish(id, read(id))
            }
        }
    }

    private fun keptNames(id: ClusterId): ClusterNames.Ready? {
        val entry = kept.value[id] ?: return null
        val usable = entry.at.elapsedNow() < policy.keepNames && entry.revision == sessions.revisions.value.of(id)
        return entry.names.takeIf { usable }
    }

    /** A live session's lists may hold names the page did not reach: they are found too. */
    private fun withCached(names: ClusterNames): ClusterNames {
        if (names !is ClusterNames.Ready) return names
        val session = sessions.live.value.firstOrNull { it.clusterId == names.cluster } ?: return names
        return names.copy(names = (names.names + session.names.cached(policy.kinds.toSet())).distinct())
    }

    private suspend fun read(id: ClusterId): ClusterNames {
        val config = clusters.find(id) ?: return ClusterNames.Failed(id, KubeFailure.UnknownCluster(id))
        // First contact pins a CA: that is for the user to do, on the "First connection" screen.
        val tls = config.endpoint.tls
        if (tls is TlsMode.Verified && tls.pin == null) return ClusterNames.Failed(id, KubeFailure.TlsUntrusted())
        val revision = sessions.revisions.value.of(id)
        val namespace = fallbackNamespace(config)
        val outcome = coroutineScope {
            val reached = CompletableDeferred<Unit>()
            val reading = async {
                sessions.glance(id, pinFirstContact = false) { session ->
                    when (val version = session.summary.serverVersion()) {
                        is Outcome.Failure -> ClusterNames.Failed(id, version.failure)
                        is Outcome.Success -> {
                            reached.complete(Unit)
                            readNames(session, namespace)
                        }
                    }
                }
            }
            val watchdog = launch {
                delay(policy.reachTimeout)
                if (!reached.isCompleted) reading.cancel()
            }
            reading.join()
            watchdog.cancel()
            if (reading.isCancelled) Outcome.Failure(KubeFailure.Timeout) else reading.await()
        }
        val names = when (outcome) {
            is Outcome.Failure -> ClusterNames.Failed(id, outcome.failure)
            is Outcome.Success -> outcome.value
        }
        if (names is ClusterNames.Ready) kept.update { it + (id to Kept(names, timeSource.markNow(), revision)) }
        return names
    }

    private suspend fun readNames(session: ClusterSession, namespace: String): ClusterNames {
        // Only a live session has learnt anything about RBAC; asking a glance's new session would cost a request.
        val knows = sessions.live.value.any { it === session }
        val reads = Semaphore(policy.parallelReads)
        val readings = coroutineScope {
            policy.kinds.map { kind ->
                async {
                    reads.withPermit {
                        withTimeoutOrNull(policy.readTimeout) { read(session, knows, kind, namespace) }
                            ?: Reading(failed = KubeFailure.Timeout)
                    }
                }
            }.awaitAll()
        }
        // Lists cut off by a lock or a renewal are no answer about the cluster.
        readings.firstNotNullOfOrNull { it.failed?.takeIf { failure -> failure in INTERRUPTIONS } }?.let {
            return ClusterNames.Failed(session.clusterId, it)
        }
        val kinds = policy.kinds
        fun kindsWhere(test: (Reading) -> Boolean) = readings.indices.filter { test(readings[it]) }.map { kinds[it] }.toSet()
        val unserved = kindsWhere { it.unserved }
        val refused = kindsWhere { it.failed is KubeFailure.Forbidden }
        val failed = kindsWhere { it.failed != null && it.failed !is KubeFailure.Forbidden }
        // A cluster whose every kind it serves failed, not for RBAC, is that failure: unreachable, not partly read.
        if (failed.isNotEmpty() && failed.size + unserved.size == kinds.size) {
            readings.firstNotNullOf { it.failed }.let { return ClusterNames.Failed(session.clusterId, it) }
        }
        return ClusterNames.Ready(
            cluster = session.clusterId,
            names = readings.flatMap { it.names },
            cut = readings.mapNotNull { it.cut },
            refused = refused,
            failed = failed,
            namespace = namespace.takeIf { readings.any { it.inNamespace } },
            unserved = unserved,
        )
    }

    private class Reading(
        val names: List<ObjectRef> = emptyList(),
        val cut: NameCut? = null,
        val failed: KubeFailure? = null,
        val inNamespace: Boolean = false,
        val unserved: Boolean = false,
    )

    private suspend fun read(session: ClusterSession, knows: Boolean, kind: GroupKind, namespace: String): Reading {
        val query = AccessQuery("list", kind.group, SearchPolicy.PLURALS[kind] ?: kind.kind.lowercase())
        suspend fun names(scope: String?): Outcome<NamePage> =
            if (knows && denied(session, scope, query)) {
                Outcome.Failure(KubeFailure.Forbidden(query, scope))
            } else {
                session.names.names(kind, scope, policy.pageLimit)
            }

        var inNamespace = false
        var page = names(null)
        if ((page as? Outcome.Failure)?.failure is KubeFailure.Forbidden && kind !in SearchPolicy.CLUSTER_SCOPED) {
            inNamespace = true
            page = names(namespace)
        }
        return when (page) {
            // A kind this server does not serve is nothing to find, not a failure.
            is Outcome.Failure -> if (page.failure is KubeFailure.UnknownKind) Reading(unserved = true) else Reading(failed = page.failure)
            is Outcome.Success -> Reading(page.value.refs, cutOf(kind, page.value), inNamespace = inNamespace)
        }
    }

    /** What the session's cache says without asking; a cache that cannot say is no denial. */
    private suspend fun denied(session: ClusterSession, namespace: String?, query: AccessQuery): Boolean = try {
        session.accessCache.holdsDenial(namespace, query)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        false
    }

    private fun cutOf(kind: GroupKind, page: NamePage): NameCut? =
        if (page.more) NameCut(kind, page.refs.size, page.remaining?.let { it + page.refs.size }) else null

    /** As Home: the namespace last looked at in this cluster, else the kubeconfig context's, else `default`. */
    private suspend fun fallbackNamespace(config: ClusterConfig): String {
        val remembered = navigation.clusterState(config.id).first().namespace as? NamespaceScope.Named
        return remembered?.name ?: config.defaultNamespace ?: "default"
    }

    private companion object {
        val INTERRUPTIONS: Set<KubeFailure> = setOf(KubeFailure.SessionClosed, KubeFailure.VaultLocked)
    }
}
