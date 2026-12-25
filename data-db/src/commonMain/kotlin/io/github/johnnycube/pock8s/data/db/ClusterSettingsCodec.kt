package io.github.johnnycube.pock8s.data.db

import io.github.johnnycube.pock8s.domain.model.ClusterSettings
import io.github.johnnycube.pock8s.domain.model.ConfirmationSetting
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The settings document of a cluster as text (`docs/spec.md`, "Cluster settings document", which has the rules). The names
 * and words below are a stored format: none is renamed or given another meaning, and none follows a Kotlin name.
 *
 * What the app does not know, a newer app's section or field, is carried through every change as it was.
 */
internal object ClusterSettingsCodec {
    /** In UTF-16 units, as Kotlin counts; SQLite's CHECK counts characters, so it never refuses what passes here. */
    const val MAX_CHARS: Int = 65_536
    private const val MAX_DEPTH = 16
    private const val MAX_ELEMENTS = 4_096
    private const val VERSION_NUMBER = 1

    private const val VERSION = "version"
    private const val METRICS = "metrics"
    private const val MODE = "mode"
    private const val ENDPOINT = "endpoint"
    private const val NAMESPACE = "namespace"
    private const val SERVICE = "service"
    private const val PORT = "port"
    private const val PATH_PREFIX = "pathPrefix"
    private const val DISMISSED_WARNING = "dismissedWarning"
    private const val CONFIRMATION = "confirmation"
    private const val HOLD = "hold"

    private val MODES = mapOf(
        "automatic" to PrometheusMode.AUTOMATIC,
        "custom" to PrometheusMode.CUSTOM,
        "off" to PrometheusMode.OFF,
    )
    private val WARNINGS = mapOf(
        "notInstalled" to PrometheusWarning.NOT_INSTALLED,
        "notAllowed" to PrometheusWarning.NOT_ALLOWED,
        "several" to PrometheusWarning.SEVERAL,
        "noAnswer" to PrometheusWarning.NO_ANSWER,
    )
    private val HOLD_ANSWERS = mapOf(
        "hold" to HoldAnswer.HOLD,
        "type" to HoldAnswer.TYPE,
    )

    val EMPTY: JsonObject = JsonObject(emptyMap())

    /** The document in [text], or null for a damaged one: too large, no JSON object, or without a version that is a number. */
    fun parse(text: String): JsonObject? {
        if (text.length > MAX_CHARS || !JsonShape.within(text, MAX_DEPTH, MAX_ELEMENTS)) return null
        val root = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return null
        val version = root[VERSION] ?: return root
        val number = (version as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()
        return root.takeIf { number != null && number > 0 }
    }

    /**
     * What the app knows of [root], each section on its own. A missing field is its default. A mode that is there and not
     * understood is not: it may be a newer app's way to say Off, so it reads as [PrometheusMode.UNREADABLE], which sends
     * nothing. In the same way a hold's answer that is not understood is [HoldAnswer.UNREADABLE], which asks for the text.
     * An endpoint that is none is no endpoint.
     */
    fun read(root: JsonObject): ClusterSettings = ClusterSettings(prometheusOf(root[METRICS]), confirmationOf(root[CONFIRMATION]))

    private fun prometheusOf(section: JsonElement?): PrometheusSetting {
        if (section == null) return PrometheusSetting()
        val metrics = section as? JsonObject ?: return PrometheusSetting(PrometheusMode.UNREADABLE)
        val mode = metrics[MODE]
        return PrometheusSetting(
            mode = if (mode == null) PrometheusMode.AUTOMATIC else MODES[mode.text()] ?: PrometheusMode.UNREADABLE,
            endpoint = (metrics[ENDPOINT] as? JsonObject)?.let(::endpointOf),
            dismissed = WARNINGS[metrics[DISMISSED_WARNING]?.text()],
        )
    }

    private fun confirmationOf(section: JsonElement?): ConfirmationSetting {
        if (section == null) return ConfirmationSetting()
        val confirmation = section as? JsonObject ?: return ConfirmationSetting(HoldAnswer.UNREADABLE)
        val hold = confirmation[HOLD] ?: return ConfirmationSetting()
        return ConfirmationSetting(HOLD_ANSWERS[hold.text()] ?: HoldAnswer.UNREADABLE)
    }

    /**
     * [root] with what differs between [before] and [after], and nothing else: a field the user did not touch is not
     * written, so its default can change later, and what the app does not know stays. An endpoint is one value: another one
     * replaces the object whole, as what a newer app wrote beside the old names belongs to those. Another mode or endpoint
     * takes the warning put away along, also one whose word the app does not know and so never sees in [before].
     */
    fun merge(root: JsonObject, before: ClusterSettings, after: ClusterSettings): JsonObject {
        val changed = buildMap {
            if (after.prometheus != before.prometheus) put(METRICS, metrics(root, before.prometheus, after.prometheus))
            if (after.confirmation != before.confirmation) put(CONFIRMATION, confirmation(root, after.confirmation))
        }
        if (changed.isEmpty()) return root
        return JsonObject(mapOf(VERSION to JsonPrimitive(VERSION_NUMBER)) + root + changed)
    }

    private fun metrics(root: JsonObject, old: PrometheusSetting, new: PrometheusSetting): JsonObject {
        val metrics = (root[METRICS] as? JsonObject).orEmpty().toMutableMap()
        if (new.mode != old.mode) metrics[MODE] = JsonPrimitive(MODES.wordOf(new.mode))
        if (new.endpoint != old.endpoint) metrics.putOrRemove(ENDPOINT, new.endpoint?.let(::objectOf))
        metrics.putOrRemove(DISMISSED_WARNING, new.dismissed?.let { JsonPrimitive(WARNINGS.wordOf(it)) })
        return JsonObject(metrics)
    }

    private fun confirmation(root: JsonObject, new: ConfirmationSetting): JsonObject =
        JsonObject((root[CONFIRMATION] as? JsonObject).orEmpty() + (HOLD to JsonPrimitive(HOLD_ANSWERS.wordOf(new.hold))))

    /** One text per content: members by name, no white space, numbers as they were written. */
    fun encode(root: JsonObject): String = sorted(root).toString()

    private fun sorted(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.entries.sortedBy { it.key }.associate { it.key to sorted(it.value) })
        is JsonArray -> JsonArray(element.map(::sorted))
        is JsonPrimitive -> element
    }

    private fun endpointOf(value: JsonObject): PrometheusEndpoint? {
        // A number only as it is written in digits: null, true and 1e3 are no port, and their text would pass for a name.
        val port = (value[PORT] as? JsonPrimitive)?.takeIf { port -> port.isString || port.content.all { it in '0'..'9' } }
        return PrometheusEndpoint(
            namespace = value[NAMESPACE]?.text() ?: return null,
            service = value[SERVICE]?.text() ?: return null,
            port = port?.content ?: return null,
            pathPrefix = if (PATH_PREFIX in value) value[PATH_PREFIX]?.text() ?: return null else "",
        ).takeIf { it.isValid }
    }

    private fun objectOf(endpoint: PrometheusEndpoint): JsonObject = JsonObject(
        buildMap {
            put(NAMESPACE, JsonPrimitive(endpoint.namespace))
            put(SERVICE, JsonPrimitive(endpoint.service))
            put(PORT, JsonPrimitive(endpoint.port))
            if (endpoint.pathPrefix.isNotEmpty()) put(PATH_PREFIX, JsonPrimitive(endpoint.pathPrefix))
        },
    )

    private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun MutableMap<String, JsonElement>.putOrRemove(name: String, value: JsonElement?) {
        if (value == null) remove(name) else put(name, value)
    }

    private fun <T> Map<String, T>.wordOf(value: T): String = entries.first { it.value == value }.key
}
