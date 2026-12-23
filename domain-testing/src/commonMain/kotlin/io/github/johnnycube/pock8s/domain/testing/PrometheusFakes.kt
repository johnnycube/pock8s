package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusPayload
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.PrometheusSample
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.model.ServicePortInfo
import io.github.johnnycube.pock8s.domain.port.PrometheusDecoder
import io.github.johnnycube.pock8s.domain.port.PrometheusPort
import io.github.johnnycube.pock8s.domain.port.PrometheusSettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlin.time.Instant

/**
 * Stands in for Prometheus behind a Service (M7-4). [services] answers the detection per selector (none by default);
 * [answer] answers every query by its PromQL, [FakePrometheus.empty] when unscripted. Records every call.
 */
class FakePrometheusPort : PrometheusPort {
    val services: MutableMap<String, Outcome<List<DetectedService>>> = mutableMapOf()
    var answer: (promql: String) -> PrometheusAnswer = { PrometheusAnswer.Body(FakePrometheus.empty) }

    /** `services <selector>` and `query <path> <namespace>/<service>:<port> <promql>`. */
    val calls: MutableList<String> = mutableListOf()

    /** The parameters of every query, in order. */
    val parameters: MutableList<List<Pair<String, String>>> = mutableListOf()

    override suspend fun services(selector: String): Outcome<List<DetectedService>> {
        calls += "services $selector"
        return services[selector] ?: Outcome.Success(emptyList())
    }

    override suspend fun query(source: PrometheusSource, path: String, parameters: List<Pair<String, String>>): PrometheusAnswer {
        val promql = parameters.firstOrNull { it.first == "query" }?.second.orEmpty()
        calls += "query $path ${source.label} $promql"
        this.parameters += parameters
        return answer(promql)
    }
}

/**
 * The fakes' text answers: one line per sample, `epochSeconds value`, of one series; `error <type>` for Prometheus's
 * own error and `refuse <REFUSAL>` for an answer the decoder refuses. No JSON in the domain's tests.
 */
object FakePrometheus {
    val empty: PrometheusPayload get() = PrometheusPayload(ByteArray(0))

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

/** The opt-in in memory: off for every cluster until saved. */
class FakePrometheusSettingsStore : PrometheusSettingsStore {
    val settings: MutableStateFlow<Map<ClusterId, PrometheusSetting>> = MutableStateFlow(emptyMap())

    override fun observe(cluster: ClusterId): Flow<PrometheusSetting> = settings.map { it[cluster] ?: PrometheusSetting.Off }

    override suspend fun save(cluster: ClusterId, setting: PrometheusSetting) {
        settings.value = if (setting.enabled) settings.value + (cluster to setting) else settings.value - cluster
    }
}
