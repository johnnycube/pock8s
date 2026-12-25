package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSettings
import io.github.johnnycube.pock8s.domain.model.ClusterSettingsRead
import io.github.johnnycube.pock8s.domain.model.ConfirmationSetting
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusPayload
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.PrometheusSample
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.ServicePortInfo
import io.github.johnnycube.pock8s.domain.model.SettingsWrite
import io.github.johnnycube.pock8s.domain.port.ClusterSettingsStore
import io.github.johnnycube.pock8s.domain.port.PrometheusDecoder
import io.github.johnnycube.pock8s.domain.port.PrometheusPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Stands in for Prometheus behind a Service. [services] answers the detection per selector in all namespaces and
 * [namespaced] per namespace and selector (none by default); [probe] answers the probe, as a Prometheus unless scripted;
 * [answer] answers every query by its PromQL, [FakePrometheus.empty] when unscripted. Records every call.
 */
class FakePrometheusPort : PrometheusPort {
    val services: MutableMap<String, Outcome<List<DetectedService>>> = mutableMapOf()
    val namespaced: MutableMap<Pair<String, String>, Outcome<List<DetectedService>>> = mutableMapOf()
    var probe: (PrometheusEndpoint) -> PrometheusAnswer = { PrometheusAnswer.Body(FakePrometheus.one) }
    var answer: (promql: String) -> PrometheusAnswer = { PrometheusAnswer.Body(FakePrometheus.empty) }

    /** How long each answer takes. With none at all, what a screen shows while it waits is over before anyone sees it. */
    var latency: Duration = Duration.ZERO

    /** While set, a list of Services waits for it: a slow server, to change something meanwhile. */
    var gate: CompletableDeferred<Unit>? = null

    /** `services <selector>` with ` in <namespace>` behind one, `probe <endpoint>` and `query <path> <endpoint> <promql>`. */
    val calls: MutableList<String> = mutableListOf()

    /** The parameters of every query, in order. */
    val parameters: MutableList<List<Pair<String, String>>> = mutableListOf()

    override suspend fun services(selector: String, namespace: String?): Outcome<List<DetectedService>> {
        calls += "services $selector" + namespace?.let { " in $it" }.orEmpty()
        gate?.await()
        delay(latency)
        return (if (namespace == null) services[selector] else namespaced[namespace to selector]) ?: Outcome.Success(emptyList())
    }

    override suspend fun probe(endpoint: PrometheusEndpoint, atSeconds: Long): PrometheusAnswer {
        calls += "probe ${endpoint.label}"
        delay(latency)
        return probe(endpoint)
    }

    override suspend fun query(endpoint: PrometheusEndpoint, path: String, parameters: List<Pair<String, String>>): PrometheusAnswer {
        val promql = parameters.firstOrNull { it.first == "query" }?.second.orEmpty()
        calls += "query $path ${endpoint.label} $promql"
        this.parameters += parameters
        delay(latency)
        return answer(promql)
    }
}

/**
 * The fakes' text answers: one line per sample, `epochSeconds value`, of one series; `error <type>` for Prometheus's
 * own error and `refuse <REFUSAL>` for an answer the decoder refuses. No JSON in the domain's tests.
 */
object FakePrometheus {
    val empty: PrometheusPayload get() = PrometheusPayload(ByteArray(0))

    /** How a Prometheus answers the probe. */
    val one: PrometheusPayload get() = series(1L to 1.0)

    fun series(vararg samples: Pair<Long, Double>): PrometheusPayload =
        PrometheusPayload(samples.joinToString("\n") { "${it.first} ${it.second}" }.encodeToByteArray())

    fun error(type: String): PrometheusPayload = PrometheusPayload("error $type".encodeToByteArray())

    fun refused(refusal: PrometheusRefusal): PrometheusPayload = PrometheusPayload("refuse ${refusal.name}".encodeToByteArray())

    fun service(namespace: String, name: String, vararg ports: Pair<String?, Int>): DetectedService =
        DetectedService(namespace, name, ports.map { ServicePortInfo(it.first, it.second) })
}

/** Reads [FakePrometheus]' text answers; a value that is no finite number is skipped, as the real decoder skips it. */
class FakePrometheusDecoder : PrometheusDecoder {
    val decoded: MutableList<PrometheusResultType> = mutableListOf()

    override fun decode(payload: PrometheusPayload, expected: PrometheusResultType): PrometheusDecoding {
        decoded += expected
        val text = payload.bytes.decodeToString()
        if (text.startsWith("error ")) return PrometheusDecoding.Failed(text.removePrefix("error "))
        if (text.startsWith("refuse ")) return PrometheusDecoding.Refused(PrometheusRefusal.valueOf(text.removePrefix("refuse ")))
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return PrometheusDecoding.Decoded(emptyList())
        val samples = lines.mapNotNull { line ->
            val (at, value) = line.split(' ')
            value.toDouble().takeIf { it.isFinite() }?.let { PrometheusSample(Instant.fromEpochSeconds(at.toLong()), it) }
        }
        return PrometheusDecoding.Decoded(listOf(samples), skipped = lines.size - samples.size)
    }
}

/** The settings documents in memory: every default until changed, as nothing is stored. */
class FakeClusterSettingsStore : ClusterSettingsStore {
    val reads: MutableStateFlow<Map<ClusterId, ClusterSettingsRead>> = MutableStateFlow(emptyMap())

    /** What [update] answers without changing anything, or an exception it throws as a database does. */
    var refuse: SettingsWrite? = null
    var failure: Exception? = null

    /** What every read throws, and a store that never answers one. */
    var readFailure: Exception? = null
    var silent: Boolean = false

    override fun observe(cluster: ClusterId): Flow<ClusterSettingsRead> = when {
        silent -> flow { awaitCancellation() }
        else -> reads.map { all ->
            readFailure?.let { throw it }
            all[cluster] ?: ClusterSettingsRead()
        }
    }

    override suspend fun update(cluster: ClusterId, change: (ClusterSettings) -> ClusterSettings): SettingsWrite {
        failure?.let { throw it }
        refuse?.let { return it }
        if (reads.value[cluster]?.damaged == true) return SettingsWrite.DAMAGED
        reads.update { it + (cluster to ClusterSettingsRead(change((it[cluster] ?: ClusterSettingsRead()).settings))) }
        return SettingsWrite.SAVED
    }

    fun prometheus(cluster: ClusterId): PrometheusSetting = reads.value[cluster]?.settings?.prometheus ?: PrometheusSetting()

    fun setPrometheus(cluster: ClusterId, setting: PrometheusSetting) =
        reads.update { it + (cluster to ClusterSettingsRead(stored(it, cluster).copy(prometheus = setting))) }

    fun holdAnswer(cluster: ClusterId): HoldAnswer = stored(reads.value, cluster).confirmation.hold

    fun setHoldAnswer(cluster: ClusterId, answer: HoldAnswer) =
        reads.update { it + (cluster to ClusterSettingsRead(stored(it, cluster).copy(confirmation = ConfirmationSetting(answer)))) }

    private fun stored(all: Map<ClusterId, ClusterSettingsRead>, cluster: ClusterId): ClusterSettings =
        all[cluster]?.settings ?: ClusterSettings()

    fun damage(cluster: ClusterId) = reads.update { it + (cluster to ClusterSettingsRead.Damaged) }
}
