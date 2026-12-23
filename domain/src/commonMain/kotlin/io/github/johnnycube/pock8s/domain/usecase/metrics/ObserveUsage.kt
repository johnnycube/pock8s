package io.github.johnnycube.pock8s.domain.usecase.metrics

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsDecoding
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsPayload
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.MetricsDecoder
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import io.github.johnnycube.pock8s.domain.usecase.identified
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Clock
import kotlin.time.Duration

/**
 * metrics-server's "top" for one screen (backlog M7-3): node or pod usage, read every [MetricsLimits.POLL_INTERVAL] for as
 * long as the flow is collected. Screens collect it only while they are on display, so nothing is read in the background,
 * and a lock closes the session, which ends the reads ([flowIn]); the unlock starts them again.
 *
 * Detection first, from discovery: `metrics.k8s.io` must be served, not stale and not failed, or the state is
 * [UsageState.Unavailable] with the reason, and the APIService's own reason when the session may read it (also when
 * discovery does not list the group: an API server may leave out an APIService it never reached, and its condition tells
 * it from one that is not installed; k3s v1.35.5 lists it as stale). A metrics API that does not answer a read (503, or 404 for a list) or answers what
 * the decoder refuses is unavailable as well, and the reads go on at the interval: the next good one shows values again.
 * Never zero instead. The permission is asked of the session's cache before the first read, as everywhere: a known
 * denial shows [UsageState.Forbidden] without a request, and a 403 makes the cache forget the namespace. A 405 says that the
 * server does not offer the read ([MetricsUnavailable.NOT_ALLOWED]); it ends the reads as a 403 does, since the same request
 * gets the same answer. Nothing here watches: metrics-server offers no watch.
 *
 * A failed or unreadable read after a good one keeps the values with [UsageState.Ready.stale]; the next good read clears it. Entries
 * the decoder skipped are counted in [UsageState.Ready.skipped], and a workload with a skipped pod or no pod read has no
 * sum: unknown, never short and never zero. Each read of one object or workload feeds [MetricsHistory].
 */
@Inject
class ObserveUsage(
    private val sessions: ClusterSessions,
    private val decoder: MetricsDecoder,
    private val history: MetricsHistory,
    private val clock: Clock,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(cluster: ClusterId, target: UsageTarget, interval: Duration = MetricsLimits.POLL_INTERVAL): Flow<UsageState> {
        if (!valid(target)) return flowOf(UsageState.Failed(KubeFailure.InvalidName(nameOf(target))))
        return sessions.flowIn(cluster, { UsageState.Failed(it) }) { session ->
            session.discovery.catalog()
                .filter { it !is DiscoveryState.Loading }
                // A failed discovery decides nothing: the read says whether the metrics API answers.
                .map { (it as? DiscoveryState.Ready)?.catalog?.let(::verdict) }
                .distinctUntilChanged()
                .transformLatest { reason ->
                    if (reason != null) {
                        emit(unavailable(session, reason))
                    } else {
                        emitAll(poll(cluster, session, target, interval))
                    }
                }
                .onStart { emit(UsageState.Loading) }
        }
    }

    private fun poll(cluster: ClusterId, session: ClusterSession, target: UsageTarget, interval: Duration): Flow<UsageState> = flow {
        val query = queryOf(target)
        val namespace = namespaceOf(target)
        val answer = session.accessCache.answer(namespace, query)
        if (answer is AccessAnswer.Denied) {
            emit(UsageState.Forbidden(session.identified(KubeFailure.Forbidden(query, namespace, answer.missing.subject))))
            return@flow
        }
        var last: UsageState.Ready? = null
        while (true) {
            val readAt = clock.now()
            val read = read(session, target)
            val next: UsageState = when (read) {
                is Read.Values -> {
                    val single = singleKey(target)
                    history.record(cluster, readAt, read.usage, start = single)
                    UsageState.Ready(
                        usage = if (single != null) read.usage.filterKeys { it == single } else read.usage,
                        readAt = readAt,
                        history = single?.let { history.of(cluster, it) }.orEmpty(),
                        pods = read.pods,
                        skipped = read.skipped,
                    ).also { last = it }
                }
                // A 503, a 404 or an answer the decoder refused after values keeps them, marked with the failure (for the
                // refused answer [UsageState.Ready.UNREADABLE]); with no values yet the state says why. Either way the
                // next read follows at the interval, so a metrics-server that comes back shows values again.
                is Read.Unavailable -> last?.copy(stale = read.failure ?: UsageState.Ready.UNREADABLE) ?: unavailable(session, read.reason)
                is Read.Failed -> when (val failure = read.failure) {
                    is KubeFailure.Forbidden -> {
                        session.accessCache.invalidate(failure.namespace)
                        emit(UsageState.Forbidden(session.identified(failure)))
                        return@flow
                    }
                    is KubeFailure.NotAllowed -> {
                        emit(UsageState.Unavailable(MetricsUnavailable.NOT_ALLOWED))
                        return@flow
                    }
                    else -> last?.copy(stale = failure) ?: UsageState.Failed(failure)
                }
            }
            emit(next)
            delay(interval)
        }
    }

    private sealed interface Read {
        class Values(val usage: Map<UsageKey, Usage>, val pods: Int? = null, val skipped: Int = 0) : Read

        /** [failure] is the read's own, when the server answered one (503, 404); none for an answer the decoder refused. */
        class Unavailable(val reason: MetricsUnavailable, val failure: KubeFailure? = null) : Read

        class Failed(val failure: KubeFailure) : Read
    }

    private suspend fun read(session: ClusterSession, target: UsageTarget): Read {
        val metrics = session.metrics
        val (outcome, nodes) = when (target) {
            UsageTarget.Nodes -> metrics.nodes() to true
            is UsageTarget.Node -> metrics.nodes(target.name) to true
            is UsageTarget.Pods -> metrics.pods(target.namespace) to false
            is UsageTarget.Pod -> metrics.pods(target.namespace, target.name) to false
            is UsageTarget.Workload -> metrics.pods(target.ref.namespace, selector = target.selector) to false
        }
        val payload: MetricsPayload = when (outcome) {
            is Outcome.Success -> outcome.value
            is Outcome.Failure -> return failed(outcome.failure, target)
        }
        val decoded = when (val answer = if (nodes) decoder.nodes(payload) else decoder.pods(payload)) {
            is MetricsDecoding.Decoded -> answer
            is MetricsDecoding.Refused -> return Read.Unavailable(MetricsUnavailable.UNREADABLE)
        }
        val entries = decoded.entries.associate { it.key to it.usage }
        if (target is UsageTarget.Workload) {
            // A sum is shown only when every selected pod was read: a skipped one would make it short, none at all zero.
            val total = if (decoded.skipped == 0 && entries.isNotEmpty()) workloadTotal(entries.values) else null
            val usage = if (total != null) entries + (workloadKey(target) to total) else entries
            return Read.Values(usage, pods = if (total != null) entries.size else null, skipped = decoded.skipped)
        }
        return Read.Values(entries, skipped = decoded.skipped)
    }

    /** The pods' sum, or null when it does not fit a [Long]. */
    private fun workloadTotal(pods: Collection<Usage>): Usage? {
        var total = Usage(0, 0)
        for (usage in pods) total = total.plusOrNull(usage) ?: return null
        return total
    }

    /**
     * A metrics API that is registered and does not serve answers 503, and 404 for a list; one pod or node it has no
     * metrics of (not running yet, or ended) is a 404 too, and that is no usage, not an unavailable API.
     */
    private fun failed(failure: KubeFailure, target: UsageTarget): Read = when {
        failure is KubeFailure.Server && failure.code == SERVICE_UNAVAILABLE -> Read.Unavailable(MetricsUnavailable.NOT_ANSWERING, failure)
        failure is KubeFailure.NotFound && (target is UsageTarget.Node || target is UsageTarget.Pod) -> Read.Values(emptyMap())
        failure is KubeFailure.NotFound -> Read.Unavailable(MetricsUnavailable.NOT_ANSWERING, failure)
        else -> Read.Failed(failure)
    }

    /** Why discovery says there are no metrics, or null when `metrics.k8s.io` is served and fresh. */
    private fun verdict(catalog: KindCatalog): MetricsUnavailable? = when {
        MetricsLimits.GROUP in catalog.failedGroups -> MetricsUnavailable.DISCOVERY_FAILED
        "${MetricsLimits.GROUP}/${MetricsLimits.VERSION}" in catalog.staleGroupVersions -> MetricsUnavailable.STALE
        catalog.find(MetricsLimits.NODE_METRICS) == null && catalog.find(MetricsLimits.POD_METRICS) == null -> MetricsUnavailable.NOT_SERVED
        else -> null
    }

    /**
     * The state for [reason], with the APIService's `Available` condition when the session may read it: its reason and
     * message are the server's words for what is wrong. An APIService that says it is not available names that. Also
     * read when discovery does not list the group: an API server may leave out an APIService it never reached, so one
     * broken from the start would look like none; only a missing APIService (404) or one the session may not read stays
     * "not installed".
     */
    private suspend fun unavailable(session: ClusterSession, reason: MetricsUnavailable): UsageState.Unavailable {
        val condition = (session.metrics.apiService() as? Outcome.Success)?.value?.let(decoder::apiService)
        val notAvailable = condition?.available == false
        if (reason == MetricsUnavailable.NOT_SERVED && !notAvailable) return UsageState.Unavailable(reason)
        val detail = condition?.let { listOfNotNull(it.reason, it.message).joinToString(": ") }
            ?.take(MetricsLimits.MAX_DETAIL_CHARS)
            ?.ifEmpty { null }
        val shown = if (notAvailable && (reason == MetricsUnavailable.NOT_ANSWERING || reason == MetricsUnavailable.NOT_SERVED)) {
            MetricsUnavailable.NOT_AVAILABLE
        } else {
            reason
        }
        return UsageState.Unavailable(shown, detail)
    }

    companion object {
        private const val SERVICE_UNAVAILABLE = 503
        private const val RESOURCE_NODES = "nodes"
        private const val RESOURCE_PODS = "pods"

        /** The key a workload's summed usage and its sparkline are kept under. */
        fun workloadKey(target: UsageTarget.Workload): UsageKey = UsageKey(target.ref.kind, target.ref.namespace, target.ref.name)

        /** The key of the one object [target] is about, or null for a list. */
        fun singleKey(target: UsageTarget): UsageKey? = when (target) {
            is UsageTarget.Node -> UsageKey(GroupKind.NODE, null, target.name)
            is UsageTarget.Pod -> UsageKey(GroupKind.POD, target.namespace, target.name)
            is UsageTarget.Workload -> workloadKey(target)
            UsageTarget.Nodes, is UsageTarget.Pods -> null
        }

        /** The permission a read of [target] needs: list or get on the metrics API's nodes or pods. */
        fun queryOf(target: UsageTarget): AccessQuery = when (target) {
            UsageTarget.Nodes -> AccessQuery("list", MetricsLimits.GROUP, RESOURCE_NODES)
            is UsageTarget.Node -> AccessQuery("get", MetricsLimits.GROUP, RESOURCE_NODES, name = target.name)
            is UsageTarget.Pods, is UsageTarget.Workload -> AccessQuery("list", MetricsLimits.GROUP, RESOURCE_PODS)
            is UsageTarget.Pod -> AccessQuery("get", MetricsLimits.GROUP, RESOURCE_PODS, name = target.name)
        }

        fun namespaceOf(target: UsageTarget): String? = when (target) {
            UsageTarget.Nodes, is UsageTarget.Node -> null
            is UsageTarget.Pods -> target.namespace
            is UsageTarget.Pod -> target.namespace
            is UsageTarget.Workload -> target.ref.namespace
        }

        private fun valid(target: UsageTarget): Boolean {
            val namespace = namespaceOf(target)
            return (namespace == null || Names.isDns1123Label(namespace)) && nameOf(target).let { it.isNotEmpty() && '/' !in it }
        }

        internal fun nameOf(target: UsageTarget): String = when (target) {
            UsageTarget.Nodes -> RESOURCE_NODES
            is UsageTarget.Pods -> target.namespace ?: RESOURCE_PODS
            is UsageTarget.Node -> target.name
            is UsageTarget.Pod -> target.name
            is UsageTarget.Workload -> target.ref.name
        }
    }
}
