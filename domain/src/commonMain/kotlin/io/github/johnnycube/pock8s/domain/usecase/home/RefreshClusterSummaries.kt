package io.github.johnnycube.pock8s.domain.usecase.home

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AttentionItem
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.model.ObservedHealth
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SummaryGap
import io.github.johnnycube.pock8s.domain.model.SummaryPolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ClusterSummaryStore
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.port.SummaryPort
import io.github.johnnycube.pock8s.domain.status.HealthRules
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.TimeSource

/** The answer of one cluster to a refresh of Home. */
data class SummaryResult(val cluster: ClusterId, val outcome: Outcome<ClusterSummary>)

/**
 * Reads the summaries of the given clusters for Home (spec, "Home across clusters") and emits each as soon as it is
 * there, in the order the clusters answer. The flow completes when every cluster has answered or was given up.
 *
 * Every cluster runs on its own: one that is unreachable, slow, locked out or in need of a login is one result among
 * the others and delays none of them (backlog M7-1). A cluster is read through `ClusterSessions.glance`, so nothing
 * runs while the app is locked, no login opens, no session slot is taken and no watch stays behind. What a summary
 * costs is fixed by [SummaryPolicy]: one `/version` request, then one page per kind in [AttentionRules.kinds], plus
 * one more page of pods on a cluster with more pods than a page, and one more per kind for a user who may list in
 * one namespace only.
 *
 * A summary that succeeded is kept as numbers and a time (`LastKnownSummary`); a failed refresh overwrites nothing,
 * so the row of a cluster that is away keeps what was known. Neither does a summary whose lists a lock or a renewal
 * cut off (it fails with `SessionClosed` or `VaultLocked`), nor one of an account that could read none of the lists.
 *
 * Use one instance for all refreshes of a screen: the limit on clusters reading at the same time belongs to it.
 */
@Inject
class RefreshClusterSummaries(
    private val sessions: ClusterSessions,
    private val clusters: ClusterRepository,
    private val navigation: NavigationStateStore,
    private val store: ClusterSummaryStore,
    private val clock: Clock,
    private val timeSource: TimeSource.WithComparableMarks,
    private val policy: SummaryPolicy = SummaryPolicy.Default,
) {
    private val reads = Semaphore(policy.parallelReads)

    operator fun invoke(clusters: Collection<ClusterId>): Flow<SummaryResult> = channelFlow {
        for (cluster in clusters.toSet()) {
            launch { send(SummaryResult(cluster, summarise(cluster))) }
        }
    }

    private suspend fun summarise(id: ClusterId): Outcome<ClusterSummary> {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        val namespace = fallbackNamespace(config)
        val outcome = coroutineScope {
            val reached = CompletableDeferred<Unit>()
            val reading = async {
                // A glance never pins: an unpinned cluster is "Not trusted yet" until the user pins it on First connection.
                sessions.glance(id) { session ->
                    val asked = timeSource.markNow()
                    when (val version = session.summary.serverVersion()) {
                        is Outcome.Failure -> version
                        is Outcome.Success -> {
                            val latency = asked.elapsedNow()
                            reached.complete(Unit)
                            Outcome.Success(reads.withPermit { read(session, version.value, latency, namespace) })
                        }
                    }
                }
            }
            // Covers the gate too: a session of the glance's own is built before anything is read.
            val watchdog = launch {
                delay(policy.reachTimeout)
                if (!reached.isCompleted) reading.cancel()
            }
            reading.join()
            watchdog.cancel()
            if (reading.isCancelled) Outcome.Failure(KubeFailure.Timeout) else reading.await().flatten()
        }
        val interrupted = (outcome as? Outcome.Success)?.value?.gaps.orEmpty()
            .firstNotNullOfOrNull { gap -> (gap as? SummaryGap.Failed)?.failure?.takeIf { it in INTERRUPTIONS } }
        // Lists cut off by a lock or a renewal are no answer: as one, they would overwrite the counts known before.
        if (interrupted != null) return Outcome.Failure(interrupted)
        if (outcome is Outcome.Success && !outcome.value.readNothing) keep(id, outcome.value)
        return outcome
    }

    /** One cluster whose answer cannot be written still has its answer shown, and the other clusters read on. */
    private suspend fun keep(id: ClusterId, summary: ClusterSummary) {
        try {
            store.save(id, summary.lastKnown())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The numbers of an earlier run stay; the next answer tries again.
        }
    }

    /**
     * Where a user who may not list cluster-wide is likely to be allowed: the namespace they last looked at in this
     * cluster, else the kubeconfig context's, else `default`. The same fallback as My Access (`BrowseContext.accessNamespace`).
     */
    private suspend fun fallbackNamespace(config: ClusterConfig): String {
        val remembered = navigation.clusterState(config.id).first().namespace as? NamespaceScope.Named
        return remembered?.name ?: config.defaultNamespace ?: "default"
    }

    private suspend fun read(session: ClusterSession, version: String, latency: Duration, namespace: String): ClusterSummary {
        val readings = coroutineScope {
            AttentionRules.kinds.map { kind ->
                async {
                    kind to (
                        withTimeoutOrNull(policy.readTimeout) { read(session.summary, kind, namespace) }
                            ?: Reading(gaps = listOf(SummaryGap.Failed(kind, KubeFailure.Timeout)))
                        )
                }
            }.awaitAll().toMap()
        }
        val found = readings.values.flatMap { it.objects }.mapNotNull { observed ->
            val verdict = HealthRules.evaluate(observed.input)
            val item = AttentionItem(session.clusterId, observed.ref, verdict, observed.since)
            item.takeIf { AttentionRules.needsAttention(observed, verdict) }
        }
        // Nodes that could not all be read have no count: a smaller number would pass for the whole cluster.
        val nodes = readings.getValue(GroupKind.NODE).takeIf { it.gaps.isEmpty() }?.objects
        return ClusterSummary(
            checkedAt = clock.now(),
            serverVersion = version,
            latency = latency,
            nodes = nodes?.let { all -> NodeCount(ready = all.count(AttentionRules::isReadyNode), total = all.size) },
            attention = found.sortedWith(AttentionRules.order).take(policy.maxAttention),
            failed = found.count { it.verdict.state == HealthState.FAILED },
            warnings = found.count { it.verdict.state == HealthState.WARNING },
            gaps = readings.values.flatMap { it.gaps },
        )
    }

    private class Reading(val objects: List<ObservedHealth> = emptyList(), val gaps: List<SummaryGap> = emptyList())

    private suspend fun read(port: SummaryPort, kind: GroupKind, namespace: String): Reading {
        val limit = policy.pageLimit
        var gaps = emptyList<SummaryGap>()
        var scope: String? = null
        var page = port.sample(kind, null, limit)
        val refused = (page as? Outcome.Failure)?.failure as? KubeFailure.Forbidden
        if (refused != null && kind != GroupKind.NODE) {
            scope = namespace
            page = port.sample(kind, namespace, limit)
            gaps = listOf(SummaryGap.NamespaceOnly(kind, namespace, refused))
        }
        val sample = when (page) {
            is Outcome.Success -> page.value
            is Outcome.Failure -> return Reading(
                gaps = listOf(if (refused != null) SummaryGap.Forbidden(kind, refused) else SummaryGap.Failed(kind, page.failure)),
            )
        }
        // A server gives an object once; one that does not is not believed for the second.
        val sampled = sample.objects.distinctBy { it.ref }
        if (!sample.more) return Reading(sampled, gaps)
        // More than a page. Pods that are pending or failed are few even on a large cluster and are the ones Home is
        // about, so they get one page of their own; a crash loop is a running pod and shows through its workload.
        val rest = if (kind == GroupKind.POD) port.sample(kind, scope, limit, notRunningOnly = true).getOrNull()?.objects else null
        val objects = (sampled + rest.orEmpty()).distinctBy { it.ref }
        val total = sample.remaining?.let { sampled.size + it }
        val truncated = SummaryGap.Truncated(kind, sampled.size, total, notRunning = objects.size - sampled.size)
        return Reading(objects, gaps + truncated)
    }

    private fun <T> Outcome<Outcome<T>>.flatten(): Outcome<T> = when (this) {
        is Outcome.Failure -> this
        is Outcome.Success -> value
    }

    private companion object {
        val INTERRUPTIONS: Set<KubeFailure> = setOf(KubeFailure.SessionClosed, KubeFailure.VaultLocked)
    }
}
