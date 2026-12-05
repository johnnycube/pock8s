package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A call that is ready to be shown to the user and then sent. */
data class PlannedCall(
    val verb: ApiCallSpec.Verb,
    val patchType: ApiCallSpec.PatchType?,
    val subresource: String?,
    /** The rendered body as JSON text. Null for a delete. */
    val body: String?,
)

/** Applies a descriptor to an object. Pure functions, no I/O. */
object DescriptorEngine {
    /** One cell per column. A missing value gives an empty cell, never an error. */
    fun cells(descriptor: ResourceDescriptor, obj: JsonObject): List<String> =
        descriptor.columns.map { it.path.firstText(obj).orEmpty() }

    /** The health the descriptor defines, or null when no rule matches and the generic tier decides. */
    fun health(descriptor: ResourceDescriptor, obj: JsonObject): HealthState? =
        descriptor.health.firstOrNull { it.condition.matches(obj) }?.state

    /** The actions that make sense for the object in its current state. */
    fun availableActions(descriptor: ResourceDescriptor, obj: JsonObject): List<ActionSpec> =
        descriptor.actions.filter { it.whenCondition?.matches(obj) ?: true }

    /**
     * Renders the call of an action. [variables] fills `{{ name }}` placeholders in string
     * values, for example `now` with an RFC 3339 timestamp. An unknown placeholder is an
     * error. A half rendered patch must never reach a cluster.
     */
    fun plan(action: ActionSpec, variables: Map<String, String>): PlannedCall = PlannedCall(
        verb = action.call.verb,
        patchType = action.call.patchType,
        subresource = action.call.subresource,
        body = action.body?.let { render(it, variables, action.id).toString() },
    )

    private val placeholder = Regex("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*}}")

    private fun render(element: JsonElement, variables: Map<String, String>, actionId: String): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { render(it.value, variables, actionId) })
        is JsonArray -> JsonArray(element.map { render(it, variables, actionId) })
        is JsonNull -> element
        is JsonPrimitive -> if (!element.isString) element else JsonPrimitive(
            placeholder.replace(element.content) { match ->
                val key = match.groupValues[1]
                variables[key] ?: throw DescriptorException("Action $actionId uses the unknown variable $key")
            },
        )
    }
}
