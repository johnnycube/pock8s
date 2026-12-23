package io.github.johnnycube.pock8s.data.observability

import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusPayload
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.PrometheusSample
import io.github.johnnycube.pock8s.domain.port.PrometheusDecoder
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.time.Instant

/**
 * Prometheus's answers to `/api/v1/query` and `/api/v1/query_range` (M7-4), read strictly: the envelope
 * `{"status":"success","data":{"resultType":…,"result":[…]}}` with only the result type the query asks for, an instant
 * `vector` or a range `matrix`. A scalar, a string or the other type is refused, and so is anything that is not this shape.
 *
 * The workload wrote the bytes, through the API server's proxy, so they are untrusted: the gateway bounded their size, and
 * the text is measured before it is parsed ([JsonShape]). More than [PrometheusLimits.MAX_SERIES] series or
 * [PrometheusLimits.MAX_POINTS] points in one is refused whole rather than cut. A sample whose time or value cannot be read,
 * or whose value is not finite (`NaN`, `+Inf`, `-Inf`), is skipped and counted. The labels of a series are not kept: the
 * built-in queries sum them away. An answer with `status: error` gives its `errorType` when it is a short code, never its
 * `error` text.
 */
internal class PrometheusJsonDecoder : PrometheusDecoder {
    override fun decode(payload: PrometheusPayload, expected: PrometheusResultType): PrometheusDecoding {
        val root = parse(payload) ?: return refused(PrometheusRefusal.NOT_PROMETHEUS)
        when (root.string("status")) {
            "success" -> Unit
            "error" -> return PrometheusDecoding.Failed(root.string("errorType")?.takeIf { ERROR_TYPE.matches(it) })
            else -> return refused(PrometheusRefusal.NOT_PROMETHEUS)
        }
        val data = root["data"] as? JsonObject ?: return refused(PrometheusRefusal.NOT_PROMETHEUS)
        val type = when (data.string("resultType")) {
            VECTOR -> PrometheusResultType.VECTOR
            MATRIX -> PrometheusResultType.MATRIX
            SCALAR, STRING -> return refused(PrometheusRefusal.WRONG_TYPE)
            else -> return refused(PrometheusRefusal.NOT_PROMETHEUS)
        }
        if (type != expected) return refused(PrometheusRefusal.WRONG_TYPE)
        val result = data["result"] as? JsonArray ?: return refused(PrometheusRefusal.NOT_PROMETHEUS)
        if (result.size > PrometheusLimits.MAX_SERIES) return refused(PrometheusRefusal.TOO_MANY)
        var skipped = 0
        val series = mutableListOf<List<PrometheusSample>>()
        for (element in result) {
            val item = element as? JsonObject ?: return refused(PrometheusRefusal.NOT_PROMETHEUS)
            if (item["metric"] !is JsonObject) return refused(PrometheusRefusal.NOT_PROMETHEUS)
            val raw = when (type) {
                PrometheusResultType.VECTOR -> listOf(item["value"] ?: return refused(PrometheusRefusal.NOT_PROMETHEUS))
                PrometheusResultType.MATRIX -> item["values"] as? JsonArray ?: return refused(PrometheusRefusal.NOT_PROMETHEUS)
            }
            if (raw.size > PrometheusLimits.MAX_POINTS) return refused(PrometheusRefusal.TOO_MANY)
            val samples = raw.mapNotNull(::sampleOf)
            skipped += raw.size - samples.size
            series += samples
        }
        return PrometheusDecoding.Decoded(series, skipped)
    }

    /** `[<unix seconds>, "<value>"]`; null for anything else and for a value that is not finite. */
    private fun sampleOf(element: JsonElement): PrometheusSample? {
        val pair = element as? JsonArray ?: return null
        if (pair.size != 2) return null
        val time = (pair[0] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: return null
        if (!time.isFinite() || time < 0 || time > MAX_SECONDS) return null
        val text = (pair[1] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        if (text.length > MAX_VALUE_CHARS) return null
        val value = text.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        return PrometheusSample(Instant.fromEpochMilliseconds((time * MILLIS).toLong()), value)
    }

    private fun parse(payload: PrometheusPayload): JsonObject? {
        val text = payload.bytes.decodeToString()
        if (!JsonShape.within(text, MAX_DEPTH, MAX_ELEMENTS)) return null
        return try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun refused(refusal: PrometheusRefusal) = PrometheusDecoding.Refused(refusal)

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        const val VECTOR = "vector"
        const val MATRIX = "matrix"
        const val SCALAR = "scalar"
        const val STRING = "string"
        const val MAX_DEPTH = 8
        const val MILLIS = 1000.0

        /** Year 5138 in seconds: a time beyond it is no sample of now. */
        const val MAX_SECONDS = 1e11
        const val MAX_VALUE_CHARS = 64

        /** Prometheus's error types are short words: `bad_data`, `timeout`, `canceled`, `execution`, `internal`, `unavailable`. */
        val ERROR_TYPE = Regex("[a-z_]{1,32}")

        /**
         * Every value of the largest answer taken (each point an array of two, each series an object with its labels),
         * and room for the envelope and a few dozen labels a series.
         */
        const val MAX_ELEMENTS = PrometheusLimits.MAX_SERIES * (PrometheusLimits.MAX_POINTS * 3 + 128) + 64
    }
}

/** The decoder the app wires. */
object PrometheusDecoders {
    fun json(): PrometheusDecoder = PrometheusJsonDecoder()
}
