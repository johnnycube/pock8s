package io.github.johnnycube.pock8s.domain.usecase.prometheus

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ChartPoint
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NoAnswerReason
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusChart
import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusDenial
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ClusterSettingsStore
import io.github.johnnycube.pock8s.domain.port.PrometheusDecoder
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import io.github.johnnycube.pock8s.domain.usecase.identified
import io.github.johnnycube.pock8s.domain.usecase.metrics.ObserveUsage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The Prometheus charts of one node, pod or workload, read every [PrometheusLimits.REFRESH_INTERVAL] for as long as the flow
 * is collected. With the cluster's charts off, or a setting that cannot be read, nothing is read and no session is opened.
 *
 * Every read goes through the cluster's session ([flowIn]), so the session's credentials, trust and consent apply as to
 * every other read, a lock ends the reads, and nothing here can trust a server (that is the trust screen's alone).
 *
 * [PrometheusDetections] says which endpoint is read; every query names the object shown, so none is sent before the
 * endpoint answered the probe. Without one the state is a warning with its cause, or nothing when the user put the warning
 * of this cause away. Never hidden is a failure of an endpoint the user entered, and any that follows charts in the same
 * session. A Prometheus that does not answer is asked again at the interval, so one that comes back shows charts again, but
 * behind a proxy that refuses the sign-in only after [PrometheusLimits.WARNING_KEPT_FOR]; the other warnings stay
 * until the detection knows something else (a look from the settings, a changed setting) or the screen is opened again after
 * that time.
 *
 * The queries are [PrometheusQueries]'s only, over a fixed [PrometheusLimits.RANGE] and [PrometheusLimits.STEP]. Each chart
 * has its own state: values, empty, a query error, an answer the decoder or the gateway refused.
 */
@Inject
class ObservePrometheus(
    private val sessions: ClusterSessions,
    private val settings: ClusterSettingsStore,
    private val detections: PrometheusDetections,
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
        val setting = settings.observe(cluster).map { it.settings.prometheus }
        val states = setting.map(PrometheusChoice::of).distinctUntilChanged().transformLatest { choice ->
            if (!choice.mode.reads) {
                emit(PrometheusState.Hidden)
            } else {
                emit(PrometheusState.Loading)
                emitAll(sessions.flowIn(cluster, { PrometheusState.Failed(it) }) { session -> read(session, choice, queries, interval) })
            }
        }
        return combine(states, setting.map { it.dismissed }.distinctUntilChanged(), ::shown).distinctUntilChanged()
    }

    /** With a warning put away nothing is announced before there are charts, so no empty section comes and goes. */
    private fun shown(state: PrometheusState, dismissed: PrometheusWarning?): PrometheusState = when {
        dismissed == null -> state
        state == PrometheusState.Loading -> PrometheusState.Hidden
        state is PrometheusState.Warning && state.dismissible && state.detection.warning == dismissed -> PrometheusState.Hidden
        else -> state
    }

    private fun read(session: ClusterSession, choice: PrometheusChoice, queries: List<BuiltInQuery>, interval: Duration) = flow {
        val cluster = session.clusterId
        while (true) {
            when (val detection = detections.look(session, choice) ?: return@flow) {
                is PrometheusDetection.Found -> {
                    val lost = charts(session, detection, queries, interval)
                    detections.record(cluster, choice, lost)
                }
                is PrometheusDetection.NoAnswer -> {
                    emit(warning(cluster, choice, detection))
                    delay(interval)
                }
                is PrometheusDetection.Unknown -> {
                    emit(PrometheusState.Failed(detection.failure))
                    delay(interval)
                }
                else -> {
                    emit(warning(cluster, choice, detection))
                    detections.status(cluster).first { it is DetectionStatus.Done && it.result != detection }
                }
            }
        }
    }

    /** The user can put a warning away in Automatic, and not one that follows charts in the same session. */
    private fun warning(cluster: ClusterId, choice: PrometheusChoice, detection: PrometheusDetection) = PrometheusState.Warning(
        detection,
        dismissible = detection.warning != null && choice.mode == PrometheusMode.AUTOMATIC && !detections.hadCharts(cluster),
    )

    /** Reads the charts of [found] at the interval until it cannot be read any more; returns why. */
    private suspend fun FlowCollector<PrometheusState>.charts(
        session: ClusterSession,
        found: PrometheusDetection.Found,
        queries: List<BuiltInQuery>,
        interval: Duration,
    ): PrometheusDetection {
        while (true) {
            when (val round = round(session, found, queries, clock.now())) {
                is Round.Lost -> return round.why
                is Round.Read -> {
                    if (round.state is PrometheusState.Ready) detections.showedCharts(session.clusterId)
                    emit(round.state)
                }
            }
            delay(interval)
        }
    }

    private sealed interface Round {
        data class Read(val state: PrometheusState) : Round

        data class Lost(val why: PrometheusDetection) : Round
    }

    private suspend fun round(
        session: ClusterSession,
        found: PrometheusDetection.Found,
        queries: List<BuiltInQuery>,
        readAt: Instant,
    ): Round {
        val endpoint = found.endpoint
        val charts = mutableListOf<PrometheusChart>()
        for (query in queries) {
            val path = if (query.type == PrometheusResultType.MATRIX) PrometheusLimits.RANGE_PATH else PrometheusLimits.QUERY_PATH
            val state = when (val answer = session.prometheus.query(endpoint, path, parameters(query, readAt))) {
                is PrometheusAnswer.Body -> chartOf(decoder.decode(answer.payload, query.type), query.measure)
                is PrometheusAnswer.Rejected -> ChartState.QueryError(code = answer.code)
                is PrometheusAnswer.Refused -> ChartState.Unreadable(answer.refusal)
                is PrometheusAnswer.NotReached ->
                    return Round.Lost(PrometheusDetection.NoAnswer(endpoint, found.how, NoAnswerReason.Proxy(answer.problem)))
                is PrometheusAnswer.Failed -> {
                    val failure = answer.failure as? KubeFailure.Forbidden ?: return Round.Read(PrometheusState.Failed(answer.failure))
                    session.accessCache.invalidate(failure.namespace)
                    return Round.Lost(PrometheusDetection.NotAllowed(PrometheusDenial.Proxy(endpoint, session.identified(failure))))
                }
            }
            charts += PrometheusChart(query.measure, state)
        }
        return Round.Read(PrometheusState.Ready(endpoint, found.how, charts, readAt))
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
        private const val NANOS_PER_CORE = 1e9
        private const val LARGEST = 9.0e18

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
