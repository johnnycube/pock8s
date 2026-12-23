package io.github.johnnycube.pock8s.domain.usecase.prometheus

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ChartPoint
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusChart
import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.PrometheusDecoder
import io.github.johnnycube.pock8s.domain.port.PrometheusSettingsStore
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import io.github.johnnycube.pock8s.domain.usecase.identified
import io.github.johnnycube.pock8s.domain.usecase.metrics.ObserveUsage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The Prometheus charts of one node, pod or workload (backlog M7-4), read every
 * [PrometheusLimits.REFRESH_INTERVAL] for as long as the flow is collected, and only while the cluster's opt-in is on: off,
 * nothing is read, not even the list of Services.
 *
 * Every read goes through the cluster's session ([flowIn]), so the session's credentials, trust and consent apply as to
 * every other read, a lock ends the reads, and nothing here can trust a server (that is the trust screen's alone).
 *
 * The Service is the one the user chose in the cluster's settings or the detail; without a choice the detection lists the
 * Services of all namespaces by the labels of [PrometheusLimits.SELECTORS] and nothing else: none is [PrometheusState.NotFound],
 * one or several are offered ([PrometheusState.Choose]) and nothing is queried until the user chose one, which is stored. A
 * label is anyone's who may create a Service, and every query names the object shown, so a Service found by its labels alone
 * is never sent a query. kube-prometheus-stack's two Services in front of one Prometheus are offered as one: its own, not
 * the operator's governing Service of the same namespace. The permissions are asked of the session's cache
 * first, `list services` for the detection and `get services/proxy` on the Service for the queries; a known denial shows
 * [PrometheusState.Forbidden] without a request, and a 403 makes the cache forget the namespace and ends the reads.
 *
 * The queries are [PrometheusQueries]'s only, over a fixed [PrometheusLimits.RANGE] and [PrometheusLimits.STEP]. Each chart
 * has its own state: values, empty, a query error, an answer the decoder or the gateway refused. A proxy that cannot reach Prometheus makes
 * the whole state [PrometheusState.Unreachable]; the reads go on at the interval, so a Prometheus that comes back shows charts
 * again.
 */
@Inject
class ObservePrometheus(
    private val sessions: ClusterSessions,
    private val settings: PrometheusSettingsStore,
    private val decoder: PrometheusDecoder,
    private val clock: Clock,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(
        cluster: ClusterId,
        target: UsageTarget,
        interval: Duration = PrometheusLimits.REFRESH_INTERVAL,
    ): Flow<PrometheusState> {
        val queries =
            PrometheusQueries.of(target) ?: return flowOf(PrometheusState.Failed(KubeFailure.InvalidName(ObserveUsage.nameOf(target))))
        return settings.observe(cluster).distinctUntilChanged().transformLatest { setting ->
            if (!setting.enabled) {
                emit(PrometheusState.Off)
            } else {
                emit(PrometheusState.Loading)
                emitAll(sessions.flowIn(cluster, { PrometheusState.Failed(it) }) { session -> read(session, setting, queries, interval) })
            }
        }
    }

    private fun read(session: ClusterSession, setting: PrometheusSetting, queries: List<BuiltInQuery>, interval: Duration) =
        flow {
            val source = setting.source ?: run {
                detect(session)
                return@flow
            }
            if (!source.isValid) {
                emit(PrometheusState.Failed(KubeFailure.InvalidName(source.label)))
                return@flow
            }
            val proxy = proxyQuery(source)
            val answer = session.accessCache.answer(source.namespace, proxy)
            if (answer is AccessAnswer.Denied) {
                emit(PrometheusState.Forbidden(session.identified(KubeFailure.Forbidden(proxy, source.namespace, answer.missing.subject))))
                return@flow
            }
            while (true) {
                val readAt = clock.now()
                val next = round(session, source, queries, readAt) ?: return@flow
                emit(next)
                delay(interval)
            }
        }

    /** One read of every chart, or null after a 403, which ends the reads (the state for it is emitted). */
    private suspend fun FlowCollector<PrometheusState>.round(
        session: ClusterSession,
        source: PrometheusSource,
        queries: List<BuiltInQuery>,
        readAt: Instant,
    ): PrometheusState? {
        val charts = mutableListOf<PrometheusChart>()
        for (query in queries) {
            val path = if (query.type == PrometheusResultType.MATRIX) PrometheusLimits.RANGE_PATH else PrometheusLimits.QUERY_PATH
            val state = when (val answer = session.prometheus.query(source, path, parameters(query, readAt))) {
                is PrometheusAnswer.Body -> chartOf(decoder.decode(answer.payload, query.type), query.measure)
                is PrometheusAnswer.Rejected -> ChartState.QueryError(code = answer.code)
                is PrometheusAnswer.Refused -> ChartState.Unreadable(answer.refusal)
                is PrometheusAnswer.NotReached -> return PrometheusState.Unreachable(source, answer.problem)
                is PrometheusAnswer.Failed -> {
                    val failure = answer.failure
                    if (failure is KubeFailure.Forbidden) {
                        session.accessCache.invalidate(failure.namespace)
                        emit(PrometheusState.Forbidden(session.identified(failure)))
                        return null
                    }
                    return PrometheusState.Failed(failure)
                }
            }
            charts += PrometheusChart(query.measure, state)
        }
        return PrometheusState.Ready(source, charts, readAt)
    }

    /** The Services found, offered to choose from, or why there are none: the state is emitted, nothing is queried. */
    private suspend fun FlowCollector<PrometheusState>.detect(session: ClusterSession) {
        val list = AccessQuery("list", "", SERVICES)
        val answer = session.accessCache.answer(null, list)
        if (answer is AccessAnswer.Denied) {
            emit(PrometheusState.Forbidden(session.identified(KubeFailure.Forbidden(list, null, answer.missing.subject))))
            return
        }
        val found = linkedMapOf<Pair<String, String>, PrometheusSource>()
        val governing = mutableSetOf<Pair<String, String>>()
        val stack = mutableSetOf<Pair<String, String>>()
        for (selector in PrometheusLimits.SELECTORS) {
            when (val listed = session.prometheus.services(selector)) {
                is Outcome.Success -> listed.value.forEach { service ->
                    val key = service.namespace to service.name
                    sourceOf(service)?.let { found.getOrPut(key) { it } } ?: return@forEach
                    if (selector == PrometheusLimits.GOVERNING_SELECTOR) governing += key
                    if (selector == PrometheusLimits.STACK_SELECTOR) stack += key
                }
                is Outcome.Failure -> {
                    val failure = listed.failure
                    if (failure is KubeFailure.Forbidden) {
                        session.accessCache.invalidate(failure.namespace)
                        emit(PrometheusState.Forbidden(session.identified(failure)))
                    } else {
                        emit(PrometheusState.Failed(failure))
                    }
                    return
                }
            }
        }
        // kube-prometheus-stack puts two Services in front of one Prometheus: offer its own, not the operator's governing one.
        val stackNamespaces = stack.map { it.first }.toSet()
        val candidates = found.filterKeys { key -> key !in governing || key in stack || key.first !in stackNamespaces }.values
        emit(
            if (candidates.isEmpty()) {
                PrometheusState.NotFound
            } else {
                PrometheusState.Choose(
                    candidates.sortedWith(compareBy({ it.namespace }, { it.service })).take(PrometheusLimits.MAX_CANDIDATES),
                )
            },
        )
    }

    private fun chartOf(decoding: PrometheusDecoding, measure: PrometheusMeasure): ChartState = when (decoding) {
        is PrometheusDecoding.Failed -> ChartState.QueryError(errorType = decoding.errorType)
        is PrometheusDecoding.Refused -> ChartState.Unreadable(decoding.refusal)
        is PrometheusDecoding.Decoded -> {
            // The built-in queries sum to one series; an `or` of two sums keeps the first.
            val series = decoding.series.firstOrNull { it.isNotEmpty() }
            if (series == null) {
                if (decoding.skipped > 0) ChartState.Values(emptyList(), decoding.skipped) else ChartState.Empty
            } else {
                val points = series.mapNotNull { sample -> valueOf(sample.value, measure)?.let { ChartPoint(sample.at, it) } }
                ChartState.Values(points, decoding.skipped + series.size - points.size)
            }
        }
    }

    companion object {
        private const val SERVICES = "services"
        private const val NANOS_PER_CORE = 1e9
        private const val LARGEST = 9.0e18

        /** The permission a query needs: `get` on `services/proxy` of the Service and port, as the path names them. */
        fun proxyQuery(source: PrometheusSource): AccessQuery = AccessQuery("get", "", SERVICES, "proxy", name = source.proxyName)

        /**
         * The Service and port the detection would read: the first port named as in [PrometheusLimits.PORT_NAMES], else
         * port 9090, else the Service's only port; null for a Service with none of these or a name the proxy refuses.
         */
        fun sourceOf(service: DetectedService): PrometheusSource? {
            val named = PrometheusLimits.PORT_NAMES.firstNotNullOfOrNull { name -> service.ports.firstOrNull { it.name == name }?.name }
            val port = named
                ?: service.ports.firstOrNull { it.port == PrometheusLimits.PORT_NUMBER }?.port?.toString()
                ?: service.ports.singleOrNull()?.let { it.name ?: it.port.toString() }
                ?: return null
            return PrometheusSource(service.namespace, service.name, port).takeIf { it.isValid }
        }

        /** The query's parameters: a range query over the last [PrometheusLimits.RANGE] ending at the step before [at]. */
        fun parameters(query: BuiltInQuery, at: Instant): List<Pair<String, String>> {
            val step = PrometheusLimits.STEP.inWholeSeconds
            val now = at.epochSeconds
            return when (query.type) {
                PrometheusResultType.MATRIX -> {
                    val end = now - now % step
                    listOf(
                        "query" to query.promql,
                        "start" to (end - PrometheusLimits.RANGE.inWholeSeconds).toString(),
                        "end" to end.toString(),
                        "step" to step.toString(),
                    )
                }
                PrometheusResultType.VECTOR -> listOf("query" to query.promql, "time" to now.toString())
            }
        }

        /** A sample in the measure's unit, or null when it is negative or does not fit: no value, never zero. */
        fun valueOf(value: Double, measure: PrometheusMeasure): Long? {
            val scaled = if (measure == PrometheusMeasure.CPU) value * NANOS_PER_CORE else value
            if (!scaled.isFinite() || scaled < 0 || scaled > LARGEST) return null
            return scaled.roundToLong()
        }
    }
}
