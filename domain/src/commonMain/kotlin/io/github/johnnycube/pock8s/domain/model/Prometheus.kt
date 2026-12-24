package io.github.johnnycube.pock8s.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The bounds of the Prometheus charts: read only, through the API server's proxy of a Service and nothing else,
 * built-in queries only, a fixed range and step, and a bounded answer. Nothing is stored but what the user set for the
 * cluster ([PrometheusSetting]); what the detection found is not.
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
     * The labels of the Services Automatic looks for, each listed on its own: kube-prometheus-stack's own Service
     * ([STACK_SELECTOR]), the Prometheus Operator's shared one ([GOVERNING_SELECTOR]), and by name the Service of the
     * prometheus-community chart and of kube-prometheus, or the VictoriaMetrics operator's `vmsingle-*`
     * ([NAME_SELECTOR]). Nothing else is looked for.
     */
    const val STACK_SELECTOR: String = "app=kube-prometheus-stack-prometheus"
    const val GOVERNING_SELECTOR: String = "operated-prometheus=true"
    const val NAME_SELECTOR: String = "app.kubernetes.io/name in (prometheus,vmsingle)"
    val SELECTORS: List<String> = listOf(STACK_SELECTOR, GOVERNING_SELECTOR, NAME_SELECTOR)

    /** The label [NAME_SELECTOR] looks at, and its value on a single-node VictoriaMetrics, which tells it from a Prometheus. */
    const val NAME_LABEL: String = "app.kubernetes.io/name"
    const val VM_SINGLE: String = "vmsingle"

    /** kube-prometheus's own Service, which the operator's shared one stands beside. */
    const val KUBE_PROMETHEUS_SERVICE: String = "prometheus-k8s"

    /** The Service port names of the web port in those installs, preferred in this order; else a number of the kind. */
    val PORT_NAMES: List<String> = listOf("web", "http-web", "http")
    val PROMETHEUS_PORTS: List<Int> = listOf(9090)
    val VM_SINGLE_PORTS: List<Int> = listOf(8429, 8428)

    /**
     * The probe: a query that names nothing of the cluster and that every server with Prometheus's query API answers with
     * one sample of 1, so an endpoint is known to be one before a query names what the user looks at.
     */
    const val PROBE_QUERY: String = "vector(1)"
    val PROBE_TIMEOUT: Duration = 10.seconds
    const val PROBE_MAX_BODY_BYTES: Long = 64L * 1024

    /** The longest one detection may take, its lists and its probe together. */
    val DETECTION_TIMEOUT: Duration = 30.seconds

    /** How long an answer that may pass by itself is kept: the API server not reached, or a Prometheus that does not answer. */
    val RETRY_AFTER: Duration = 30.seconds

    /** A Service that was found and is gone is looked for again at most this often. */
    val LOOK_AGAIN_AFTER: Duration = 5.minutes

    /**
     * How long "nothing found", "several", a denial and a sign-in refused by a proxy in front of Prometheus are kept: a
     * chart screen opened later looks again, so a Prometheus installed or a permission granted meanwhile shows its charts,
     * also behind a warning that was put away.
     */
    val WARNING_KEPT_FOR: Duration = 10.minutes

    private const val MAX_PREFIX = 200
    private const val MAX_PREFIX_SEGMENTS = 8
    private val PREFIX_SEGMENT = Regex("[A-Za-z0-9._~-]{1,63}")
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

    /**
     * What may stand in front of the query API's path: nothing, or `/a/b` of plain segments. No `?`, `#`, `%`, `\`, `:`,
     * space, empty segment, `.` or `..`, so what the user typed is what is sent and nothing leaves the Service's proxy path.
     */
    fun isPathPrefix(prefix: String): Boolean {
        if (prefix.isEmpty()) return true
        if (prefix.length > MAX_PREFIX || !prefix.startsWith('/')) return false
        val segments = prefix.substring(1).split('/')
        return segments.size <= MAX_PREFIX_SEGMENTS && segments.all { PREFIX_SEGMENT.matches(it) && it != "." && it != ".." }
    }
}

/**
 * Where the charts are read: a Service, its port (a name, or a number as text) and what stands in front of the query API's
 * path. Never a URL. Valid only as [isValid] says; nothing else is ever sent.
 */
data class PrometheusEndpoint(val namespace: String, val service: String, val port: String, val pathPrefix: String = "") {
    val isValid: Boolean get() = PrometheusEndpointField.entries.all { it.accepts(of(it)) }

    /** `monitoring/prometheus:web`, with the path prefix behind it, as the screens name it. */
    val label: String get() = "$namespace/$service:$port$pathPrefix"

    /**
     * The name the API server authorizes a proxy request by: the path's segment, `prometheus:web`, not the Service's
     * name alone. A `services/proxy` rule limited to `prometheus` is refused for this path (measured on k3s v1.35.5).
     */
    val proxyName: String get() = "$service:$port"

    fun of(field: PrometheusEndpointField): String = when (field) {
        PrometheusEndpointField.NAMESPACE -> namespace
        PrometheusEndpointField.SERVICE -> service
        PrometheusEndpointField.PORT -> port
        PrometheusEndpointField.PATH_PREFIX -> pathPrefix
    }
}

/** One value of a [PrometheusEndpoint] as the user types it: the rule it is cleaned by while typing, and the one it must meet. */
enum class PrometheusEndpointField(val maxLength: Int) {
    NAMESPACE(63),
    SERVICE(63),
    PORT(15),
    PATH_PREFIX(200),
    ;

    /** [text] without white space and control characters, in lowercase but for the path, whose case counts, and cut to its length. */
    fun clean(text: String): String {
        val plain = text.filterNot { it.isWhitespace() || it.isISOControl() }
        return (if (this == PATH_PREFIX) plain else plain.lowercase()).take(maxLength)
    }

    fun accepts(value: String): Boolean = when (this) {
        NAMESPACE -> Names.isDns1123Label(value)
        SERVICE -> PrometheusLimits.isServiceName(value)
        PORT -> PrometheusLimits.isPort(value)
        PATH_PREFIX -> PrometheusLimits.isPathPrefix(value)
    }
}

/** Where a cluster's charts come from. */
enum class PrometheusMode {
    /** The detection looks for a known Prometheus; the default. */
    AUTOMATIC,

    /** The endpoint the user entered, and no other. */
    CUSTOM,

    /** No charts, no warning and no request. */
    OFF,

    /**
     * A choice is stored that this version cannot read (a newer app's word, a damaged document). It may have been Off, so it
     * is treated like Off until the user chooses again. Never stored.
     */
    UNREADABLE,
    ;

    /** Whether anything may be sent for the charts. */
    val reads: Boolean get() = this == AUTOMATIC || this == CUSTOM
}

/** What a warning is about, as far as the user can put it away: a warning with another cause is shown all the same. */
enum class PrometheusWarning { NOT_INSTALLED, NOT_ALLOWED, SEVERAL, NO_ANSWER }

/**
 * What the user set for the Prometheus charts of one cluster. [endpoint] is kept in every mode and read in
 * [PrometheusMode.CUSTOM] only. [dismissed] hides the warning of that cause and nothing else: the detection goes on.
 */
data class PrometheusSetting(
    val mode: PrometheusMode = PrometheusMode.AUTOMATIC,
    val endpoint: PrometheusEndpoint? = null,
    val dismissed: PrometheusWarning? = null,
)

/** By which mark a Prometheus was found, for the screens to say. */
enum class FoundBy {
    KUBE_PROMETHEUS_STACK,

    /** The operator's shared Service, in front of every Prometheus of its namespace. */
    PROMETHEUS_OPERATOR,
    PROMETHEUS_NAME,
    VM_SINGLE,

    /** Entered by the user. */
    CUSTOM,
}

/** What the detection may not do. */
sealed interface PrometheusDenial {
    val failure: KubeFailure.Forbidden

    /** Listing Services in all namespaces, so nothing could be looked for. */
    data class ListServices(override val failure: KubeFailure.Forbidden) : PrometheusDenial

    /** Reading [endpoint] through the API server's proxy. */
    data class Proxy(val endpoint: PrometheusEndpoint, override val failure: KubeFailure.Forbidden) : PrometheusDenial
}

/** Why an endpoint gives no charts although the app may read it. */
sealed interface NoAnswerReason {
    /** The API server could not hand the request on. */
    data class Proxy(val problem: ProxyProblem) : NoAnswerReason

    /** The workload answered with an error code of its own: a proxy in front of it (401, 403) or a wrong path prefix (404). */
    data class Rejected(val code: Int) : NoAnswerReason {
        /** A proxy in front of Prometheus wants a sign-in, which the API server never passes on: it does not pass by itself. */
        val refusesSignIn: Boolean get() = code == UNAUTHORIZED || code == FORBIDDEN

        private companion object {
            const val UNAUTHORIZED = 401
            const val FORBIDDEN = 403
        }
    }

    /** Something answered, but not as Prometheus's query API does. */
    data object NotPrometheus : NoAnswerReason
}

/** What is known of a cluster's Prometheus in this session. */
sealed interface PrometheusDetection {
    /** [endpoint] answered the probe, so the charts are read from it. */
    data class Found(val endpoint: PrometheusEndpoint, val how: FoundBy) : PrometheusDetection

    /** No Service carries one of the marks of [PrometheusLimits.SELECTORS]. */
    data object NotInstalled : PrometheusDetection

    data class NotAllowed(val what: PrometheusDenial) : PrometheusDetection

    data class NoAnswer(val endpoint: PrometheusEndpoint, val how: FoundBy, val why: NoAnswerReason) : PrometheusDetection

    /**
     * Several Services carry the marks and none is read: whoever may create a Service can set them, and a ranking would let
     * such a Service win and receive the names of what the user opens. The user picks one. [more] when there are others
     * beyond [candidates], which are [PrometheusLimits.MAX_CANDIDATES] at most.
     */
    data class Ambiguous(val candidates: List<Found>, val more: Boolean = false) : PrometheusDetection

    /** [PrometheusMode.CUSTOM] without a valid endpoint. */
    data object NotSetUp : PrometheusDetection

    /** The API server itself could not be asked. Says nothing about Prometheus, so it is no warning and is soon asked again. */
    data class Unknown(val failure: KubeFailure) : PrometheusDetection

    /** The cause under which the user can put the warning away, or null where it always shows. */
    val warning: PrometheusWarning? get() = when (this) {
        NotInstalled -> PrometheusWarning.NOT_INSTALLED
        is NotAllowed -> PrometheusWarning.NOT_ALLOWED
        is Ambiguous -> PrometheusWarning.SEVERAL
        is NoAnswer -> PrometheusWarning.NO_ANSWER
        is Found, NotSetUp, is Unknown -> null
    }
}

/** What the cluster's settings say of the detection. */
sealed interface DetectionStatus {
    /** Nothing was sent for it in this session. */
    data object NotLooked : DetectionStatus

    data object Looking : DetectionStatus

    /** [afterCharts] when charts were shown earlier in this session, so that a warning now is news. */
    data class Done(val result: PrometheusDetection, val afterCharts: Boolean = false) : DetectionStatus {
        /** The cause the user can put away in Automatic: none of a warning that follows charts in the same session. */
        val dismissible: PrometheusWarning? get() = result.warning.takeUnless { afterCharts }
    }
}

/** One port of a Service as the detection reads it: its name, when it has one, and its number. */
data class ServicePortInfo(val name: String?, val port: Int)

/**
 * A Service the detection found by its labels. Names as the API server holds them; ports at most a few. [selectsPods] is
 * false for one that points where its author says instead of at pods it selects: an `ExternalName`, or a Service without a
 * selector, whose endpoints are written by hand. Automatic never reads such a one. [vmSingle] is true for one whose
 * [PrometheusLimits.NAME_LABEL] says [PrometheusLimits.VM_SINGLE]. [selector] is what its pods must be labelled, as its
 * `spec.selector` says.
 */
data class DetectedService(
    val namespace: String,
    val name: String,
    val ports: List<ServicePortInfo>,
    val selectsPods: Boolean = true,
    val vmSingle: Boolean = false,
    val selector: Map<String, String> = emptyMap(),
) {
    /** Whether every pod of [other] is one of this Service's too: its selector asks for nothing [other]'s does not. */
    fun covers(other: DetectedService): Boolean =
        namespace == other.namespace && selector.isNotEmpty() && other.selector.entries.containsAll(selector.entries)
}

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

/** What a screen shows of Prometheus for one object. */
sealed interface PrometheusState {
    data object Loading : PrometheusState

    /** Nothing to show and nothing said: turned off for the cluster, or the user put this warning away. */
    data object Hidden : PrometheusState

    /** No charts, and why. [dismissible] where "Don't show again" can hide a warning of this cause. */
    data class Warning(val detection: PrometheusDetection, val dismissible: Boolean) : PrometheusState

    data class Failed(val failure: KubeFailure) : PrometheusState

    /** The charts of [endpoint], and [how] it was found. */
    data class Ready(
        val endpoint: PrometheusEndpoint,
        val how: FoundBy,
        val charts: List<PrometheusChart>,
        val readAt: Instant,
    ) : PrometheusState
}
