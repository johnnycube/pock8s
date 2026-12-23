package io.github.johnnycube.pock8s.data.observability

import io.github.johnnycube.pock8s.domain.model.ApiServiceCondition
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.MetricsDecoding
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsPayload
import io.github.johnnycube.pock8s.domain.model.MetricsRefusal
import io.github.johnnycube.pock8s.domain.model.Quantities
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageEntry
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.port.MetricsDecoder
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * metrics-server's answers (M7-3): `NodeMetricsList` and `PodMetricsList` of `metrics.k8s.io/v1beta1`, or one `NodeMetrics`
 * or `PodMetrics`, and the `Available` condition of an APIService.
 *
 * The text is measured before it is parsed ([JsonShape]), so nesting or a count of values built to exhaust the parser is
 * refused first; the gateway already bounded its size. An answer of another kind, or with more than
 * [MetricsLimits.MAX_ITEMS] entries, is refused whole rather than cut, so no list and no workload's sum is short. An entry
 * whose name or usage cannot be read is skipped and counted: a quantity the app cannot read is unknown, never zero. A pod's
 * usage is the sum of its containers, as `kubectl top pod` shows it; a sum that does not fit a [Long] skips the pod too.
 */
internal class MetricsJsonDecoder : MetricsDecoder {
    override fun nodes(payload: MetricsPayload): MetricsDecoding {
        val items = items(payload, NODE_LIST, NODE) ?: return MetricsDecoding.Refused(MetricsRefusal.NOT_METRICS)
        if (items.size > MetricsLimits.MAX_ITEMS) return MetricsDecoding.Refused(MetricsRefusal.TOO_MANY)
        val entries = items.mapNotNull { item ->
            val name = item.metadata("name") ?: return@mapNotNull null
            val usage = usageOf(item["usage"]) ?: return@mapNotNull null
            UsageEntry(UsageKey(GroupKind.NODE, null, name), usage, item.timestamp(), item.window())
        }
        return MetricsDecoding.Decoded(entries, skipped = items.size - entries.size)
    }

    override fun pods(payload: MetricsPayload): MetricsDecoding {
        val items = items(payload, POD_LIST, POD) ?: return MetricsDecoding.Refused(MetricsRefusal.NOT_METRICS)
        if (items.size > MetricsLimits.MAX_ITEMS) return MetricsDecoding.Refused(MetricsRefusal.TOO_MANY)
        val entries = items.mapNotNull { item ->
            val name = item.metadata("name") ?: return@mapNotNull null
            val namespace = item.metadata("namespace") ?: return@mapNotNull null
            val containers = item["containers"] as? JsonArray ?: return@mapNotNull null
            var sum = Usage.Zero
            for (container in containers) {
                val usage = usageOf((container as? JsonObject)?.get("usage")) ?: return@mapNotNull null
                // A sum that does not fit is unknown, like a quantity that does not.
                sum = sum.plusOrNull(usage) ?: return@mapNotNull null
            }
            UsageEntry(UsageKey(GroupKind.POD, namespace, name), sum, item.timestamp(), item.window())
        }
        return MetricsDecoding.Decoded(entries, skipped = items.size - entries.size)
    }

    override fun apiService(payload: MetricsPayload): ApiServiceCondition? {
        val root = parse(payload) ?: return null
        if (root.string("kind") != API_SERVICE) return null
        val conditions = (root["status"] as? JsonObject)?.get("conditions") as? JsonArray ?: return null
        val available = conditions.filterIsInstance<JsonObject>().firstOrNull { it.string("type") == AVAILABLE } ?: return null
        val status = when (available.string("status")) {
            "True" -> true
            "False" -> false
            else -> null
        }
        return ApiServiceCondition(status, available.string("reason"), available.string("message"))
    }

    /** The entries of a list of [listKind], or the one object of [itemKind]; null for anything else. */
    private fun items(payload: MetricsPayload, listKind: String, itemKind: String): List<JsonObject>? {
        val root = parse(payload) ?: return null
        return when (root.string("kind")) {
            listKind -> (root["items"] as? JsonArray)?.map { it as? JsonObject ?: return null }
            itemKind -> listOf(root)
            else -> null
        }
    }

    private fun parse(payload: MetricsPayload): JsonObject? {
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

    private fun usageOf(element: JsonElement?): Usage? {
        val usage = element as? JsonObject ?: return null
        val cpu = usage.string("cpu")?.let(Quantities::cpuNanocores) ?: return null
        val memory = usage.string("memory")?.let(Quantities::bytes) ?: return null
        return Usage(cpu, memory)
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.metadata(key: String): String? =
        (get("metadata") as? JsonObject)?.string(key)?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME && '/' !in it }

    private fun JsonObject.timestamp(): Instant? = string("timestamp")?.let { runCatchingParse { Instant.parse(it) } }

    private fun JsonObject.window(): Duration? = string("window")?.let(Duration::parseOrNull)

    private inline fun <T> runCatchingParse(block: () -> T): T? = try {
        block()
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val NODE_LIST = "NodeMetricsList"
        const val NODE = "NodeMetrics"
        const val POD_LIST = "PodMetricsList"
        const val POD = "PodMetrics"
        const val API_SERVICE = "APIService"
        const val AVAILABLE = "Available"
        const val MAX_NAME = 253
        const val MAX_DEPTH = 16

        /** About 30 values for a pod with a few containers, so [MetricsLimits.MAX_ITEMS] of them and room to spare. */
        const val MAX_ELEMENTS = MetricsLimits.MAX_ITEMS * 64
    }
}

/** The decoder the app wires. */
object MetricsDecoders {
    fun json(): MetricsDecoder = MetricsJsonDecoder()
}
