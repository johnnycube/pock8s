package io.github.johnnycube.pock8s.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The bounds of the Prometheus charts (backlog M7-4): read only, through the API server's proxy of
 * a Service and nothing else, built-in queries only, a fixed range and step, and a bounded answer. Nothing is stored but
 * the per-cluster opt-in and the Service the user chose ([PrometheusSetting]).
 */
object PrometheusLimits {
    /** The two paths of Prometheus's HTTP API the app reads; the gateway refuses any other. */
    const val QUERY_PATH: String = "/api/v1/query"
    const val RANGE_PATH: String = "/api/v1/query_range"

    /** The span a chart shows, ending now. */
    val RANGE: Duration = 1.hours

    /** The distance of two points of a chart: [RANGE] / [STEP] + 1 = 61 points a series. */
    val STEP: Duration = 60.seconds

    /** How often a screen on display reads the charts again: once a step, so each read adds about one point. */
    val REFRESH_INTERVAL: Duration = 60.seconds

    /** The longest a query may take, the proxy included; well below the 5 minutes kube-kmp allows. */
    val TIMEOUT: Duration = 20.seconds

    /**
     * The largest answer read, 1 MiB: below kube-kmp's default of 4 MiB for a proxied GET. A built-in query sums to one
     * series of 61 points, about 2 KiB; anything near the limit is no answer of these queries.
     */
    const val MAX_BODY_BYTES: Long = 1024L * 1024

    /** The series of one answer the decoder takes; more is refused, not cut. The built-in queries sum to one. */
    const val MAX_SERIES: Int = 16

    /** The points of one series the decoder takes; more is refused, not cut. Prometheus itself stops at 11,000. */
    const val MAX_POINTS: Int = 1_000

    /** The largest answer of one list of Services in the detection, and the most Services it reads per label. */
    const val MAX_SERVICE_BYTES: Long = 1024L * 1024
    const val MAX_SERVICES: Int = 50

    /** The Services offered at most when several match. */
    const val MAX_CANDIDATES: Int = 20

    /**
     * The labels a Prometheus Service carries in the common installs, each listed on its own (a label selector cannot
     * say "or"): the prometheus-community chart and many others (`app.kubernetes.io/name=prometheus`), the operator's
     * governing Service (`operated-prometheus=true`) and kube-prometheus-stack's own Service
     * (`app=kube-prometheus-stack-prometheus`). Nothing else is probed.
     */
    val SELECTORS: List<String> = listOf(
        "app.kubernetes.io/name=prometheus",
        "operated-prometheus=true",
        "app=kube-prometheus-stack-prometheus",
    )

    /**
     * The operator's governing Service (headless, in front of every Prometheus of its namespace) and kube-prometheus-stack's
     * own Service. Where the second is in a namespace, the first in that namespace is the same Prometheus and is not offered.
     */
    const val GOVERNING_SELECTOR: String = "operated-prometheus=true"
    const val STACK_SELECTOR: String = "app=kube-prometheus-stack-prometheus"

    /** The Service port names of Prometheus's web port in those installs, preferred in this order; else port 9090. */
    val PORT_NAMES: List<String> = listOf("web", "http-web", "http")
    const val PORT_NUMBER: Int = 9090

    private val SERVICE_NAME = Regex("[a-z]([-a-z0-9]*[a-z0-9])?")
    private val PORT_NAME = Regex("[a-z0-9]([-a-z0-9]*[a-z0-9])?")
    private val PORT_DIGITS = Regex("[1-9][0-9]{0,4}")
    private const val MAX_SERVICE_NAME = 63
    private const val MAX_PORT_NAME = 15
    private const val MAX_PORT = 65535

    /** A Service name the API server accepts (DNS-1035 label), so it cannot reach another path. */
    fun isServiceName(name: String): Boolean = name.length <= MAX_SERVICE_NAME && SERVICE_NAME.matches(name)

    /** A port number from 1 to 65535 as text, or a port name (IANA service name). */
    fun isPort(port: String): Boolean {
        val number = PORT_DIGITS.matches(port) && port.toInt() <= MAX_PORT
        val name = port.length <= MAX_PORT_NAME && PORT_NAME.matches(port) && "--" !in port && port.any { it in 'a'..'z' }
        return number || name
    }
}

/** A Prometheus behind a Service: the port is its name or its number as text. Valid only as [isValid] says. */
data class PrometheusSource(val namespace: String, val service: String, val port: String) {
    val isValid: Boolean get() = Names.isDns1123Label(namespace) && PrometheusLimits.isServiceName(service) && PrometheusLimits.isPort(port)

    /** `monitoring/prometheus:web`, as the screens name it. */
    val label: String get() = "$namespace/$service:$port"

    /**
     * The name the API server authorizes a proxy request by: the path's segment, `prometheus:web`, not the Service's
     * name alone. A `services/proxy` rule limited to `prometheus` is refused for this path (measured on k3s v1.35.5).
     */
    val proxyName: String get() = "$service:$port"
}

/**
 * The per-cluster opt-in (schema 7, migration 6): off unless the user turned it on in the cluster's settings, and then the
 * Service the user chose, or none yet (the detection then offers what it finds).
 */
data class PrometheusSetting(val enabled: Boolean = false, val source: PrometheusSource? = null) {
    companion object {
        val Off: PrometheusSetting = PrometheusSetting()
    }
}

/** One port of a Service as the detection reads it: its name, when it has one, and its number. */
data class ServicePortInfo(val name: String?, val port: Int)

/** A Service the detection found by its labels. Names as the API server holds them; ports at most a few. */
data class DetectedService(val namespace: String, val name: String, val ports: List<ServicePortInfo>)

/** The bytes of one answer of Prometheus, through the proxy, for the decoder. Untrusted: the workload wrote them. */
class PrometheusPayload(val bytes: ByteArray) {
    override fun toString(): String = "PrometheusPayload(${bytes.size} bytes)"
}

/** What the API server said when it could not hand a GET to Prometheus (kube-kmp's `ServiceProxyFailure`). */
enum class ProxyProblem {
    /** The Service is gone. */
    SERVICE_NOT_FOUND,

    /** The Service has no such port. */
    PORT_NOT_FOUND,

    /** No ready endpoint: Prometheus is not running, not ready, or the port name is not among its endpoints. */
    NO_ENDPOINTS,

    /** The API server could not reach the endpoint: down, wrong scheme, or a network policy keeps it out. */
    UNREACHABLE,

    /** No answer within [PrometheusLimits.TIMEOUT]. */
    TIMEOUT,
}

/** The answer of one GET through the proxy, as the gateway hands it on. */
sealed interface PrometheusAnswer {
    data class Body(val payload: PrometheusPayload) : PrometheusAnswer

    /** The API server could not reach Prometheus. */
    data class NotReached(val problem: ProxyProblem) : PrometheusAnswer

    /**
     * Prometheus answered with an error code of its own ([code], for example 400 for a query it refuses or 503 for one
     * that timed out). Its body is not read: the workload wrote it.
     */
    data class Rejected(val code: Int) : PrometheusAnswer

    /** An answer not read at all, as it was larger than [PrometheusLimits.MAX_BODY_BYTES] ([PrometheusRefusal.TOO_LARGE]). */
    data class Refused(val refusal: PrometheusRefusal) : PrometheusAnswer

    /**
     * Anything else: the API server's own 403 (needs `get` on `services/proxy`) or 401 (its refusal of the credentials), a
     * lost session, a connection to the API server that failed.
     */
    data class Failed(val failure: KubeFailure) : PrometheusAnswer
}

/** Which of the two shapes of Prometheus's answer a query expects: an instant vector or a range matrix. */
enum class PrometheusResultType { VECTOR, MATRIX }

/** One value of a series as Prometheus wrote it. Only finite values come out of the decoder. */
data class PrometheusSample(val at: Instant, val value: Double)

/** Why an answer of Prometheus was not read. Nothing of the answer goes with it. */
enum class PrometheusRefusal {
    /** Not JSON, or JSON that is no answer of Prometheus's query API. */
    NOT_PROMETHEUS,

    /** An answer of another result type than the query asks for (a scalar, a string, a matrix for an instant query). */
    WRONG_TYPE,

    /** More than [PrometheusLimits.MAX_SERIES] series or [PrometheusLimits.MAX_POINTS] points in one. */
    TOO_MANY,

    /** More than [PrometheusLimits.MAX_BODY_BYTES]: the gateway stops reading before any decoding. */
    TOO_LARGE,
}

/**
 * The decoder's answer. [Decoded.series] holds each series' finite samples; [Decoded.skipped] counts the samples it could
 * not read or that were not finite (`NaN`, `+Inf`): no value, never zero. [Failed] is Prometheus's own `status: error`;
 * [Failed.errorType] is its short code (`bad_data`, `timeout`, `execution`) when it is one, never its message.
 */
sealed interface PrometheusDecoding {
    data class Decoded(val series: List<List<PrometheusSample>>, val skipped: Int = 0) : PrometheusDecoding

    data class Failed(val errorType: String?) : PrometheusDecoding

    data class Refused(val refusal: PrometheusRefusal) : PrometheusDecoding
}

/** What a chart measures: its unit decides how its values are written. */
enum class PrometheusMeasure {
    /** CPU in nanocores, from cores per second. */
    CPU,

    /** Memory, the working set, in bytes. */
    MEMORY,

    /** Container restarts within the last hour, a count. */
    RESTARTS,
}

/** One point of a chart, in the measure's unit (nanocores, bytes, a count). */
data class ChartPoint(val at: Instant, val value: Long)

/** What one chart shows. */
sealed interface ChartState {
    /** [points] oldest first; [skipped] the values Prometheus sent that are no number (`NaN`) or do not fit. */
    data class Values(val points: List<ChartPoint>, val skipped: Int = 0) : ChartState

    /** Prometheus has no series for the query: the metric is not scraped, or the object has no data in the range. */
    data object Empty : ChartState

    /** Prometheus refused or failed the query: [errorType] its code from the answer, or [code] the HTTP status. */
    data class QueryError(val errorType: String? = null, val code: Int? = null) : ChartState

    /** An answer the decoder refused ([refusal]). */
    data class Unreadable(val refusal: PrometheusRefusal) : ChartState
}

data class PrometheusChart(val measure: PrometheusMeasure, val state: ChartState)

/**
 * What a screen shows of Prometheus for one object. [Off] reads nothing. [NotFound] and [Choose] come from the
 * detection, [Forbidden] from a denied list of Services or a denied `services/proxy`, [Unreachable] from the API
 * server's proxy, and [Ready] holds the charts, each with its own state (values, empty, query error).
 */
sealed interface PrometheusState {
    data object Loading : PrometheusState

    /** Turned off for the cluster, the default. */
    data object Off : PrometheusState

    /** On, and no Service carries one of the labels of [PrometheusLimits.SELECTORS]. */
    data object NotFound : PrometheusState

    /**
     * On, no Service chosen yet, and one or several match: the user picks one, also when there is only one. A Service's
     * labels are anyone's who may create a Service, and every query names what the user opens, so nothing is sent to a
     * Service before the user chose it.
     */
    data class Choose(val candidates: List<PrometheusSource>) : PrometheusState

    data class Forbidden(val failure: KubeFailure.Forbidden) : PrometheusState

    data class Unreachable(val source: PrometheusSource, val problem: ProxyProblem) : PrometheusState

    data class Failed(val failure: KubeFailure) : PrometheusState

    /** The charts of [source], the Service the user chose. */
    data class Ready(val source: PrometheusSource, val charts: List<PrometheusChart>, val readAt: Instant) : PrometheusState
}
