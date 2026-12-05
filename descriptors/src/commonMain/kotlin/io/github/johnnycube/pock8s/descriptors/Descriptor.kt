package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class DescriptorException(message: String) : IllegalArgumentException(message)

/** A test on an object, written as plain data. There is no expression language to inject into. */
sealed interface Condition {
    fun matches(obj: JsonElement): Boolean

    data class Equals(val path: JsonPath, val value: String) : Condition {
        override fun matches(obj: JsonElement) = path.firstText(obj) == value
    }

    /** Also true when the field is missing, so `suspend notEquals true` holds for absent fields. */
    data class NotEquals(val path: JsonPath, val value: String) : Condition {
        override fun matches(obj: JsonElement) = path.firstText(obj) != value
    }

    data class Exists(val path: JsonPath, val expected: Boolean) : Condition {
        override fun matches(obj: JsonElement): Boolean {
            val found = path.first(obj)
            return (found != null && found !is JsonNull) == expected
        }
    }

    data class In(val path: JsonPath, val values: Set<String>) : Condition {
        override fun matches(obj: JsonElement) = path.firstText(obj) in values
    }

    data class AllOf(val conditions: List<Condition>) : Condition {
        override fun matches(obj: JsonElement) = conditions.all { it.matches(obj) }
    }

    data class AnyOf(val conditions: List<Condition>) : Condition {
        override fun matches(obj: JsonElement) = conditions.any { it.matches(obj) }
    }
}

data class KindMatch(val group: String, val kind: String)

enum class ColumnFormat { TEXT, STATUS, FLAG, AGE, NUMBER }

data class ColumnSpec(val name: String, val path: JsonPath, val format: ColumnFormat = ColumnFormat.TEXT)

data class HealthRule(val state: HealthState, val condition: Condition)

/** A link to other objects: one reference under [ref], or a list of entries under [list]. */
data class RelationSpec(val name: String, val ref: JsonPath? = null, val list: JsonPath? = null)

/**
 * The one API call an action may issue. The same declaration drives the RBAC check and the
 * preview the app shows before the first run of an imported action.
 */
data class ApiCallSpec(val verb: Verb, val patchType: PatchType? = null, val subresource: String? = null) {
    enum class Verb { PATCH, CREATE, DELETE }
    enum class PatchType { MERGE, JSON, STRATEGIC }
}

data class ActionSpec(
    val id: String,
    val label: String,
    val call: ApiCallSpec,
    /** The action is offered only while this holds. Null means always. */
    val whenCondition: Condition? = null,
    /** Request body. String values may hold `{{ variables }}`. */
    val body: JsonElement? = null,
)

/** Makes one kind more comfortable. Everything it adds is optional. */
data class ResourceDescriptor(
    val name: String,
    val match: KindMatch,
    val aliases: List<String> = emptyList(),
    val columns: List<ColumnSpec> = emptyList(),
    val health: List<HealthRule> = emptyList(),
    val relations: List<RelationSpec> = emptyList(),
    val drill: DrillTarget? = null,
    val actions: List<ActionSpec> = emptyList(),
)

/**
 * Reads a descriptor from its JSON tree. YAML files are converted to the same tree first.
 * Every problem is reported with the field it concerns. A broken descriptor never loads
 * half way. The app then falls back to the generic view.
 */
object DescriptorParser {
    const val API_VERSION = "descriptors.pock8s.johnnycube.github.io/v1alpha1"
    const val KIND = "ResourceDescriptor"

    fun parse(root: JsonObject): ResourceDescriptor {
        val apiVersion = root.text("apiVersion")
        if (apiVersion != API_VERSION) throw DescriptorException("apiVersion must be $API_VERSION, found $apiVersion")
        if (root.text("kind") != KIND) throw DescriptorException("kind must be $KIND")
        val name = root.child("metadata")?.text("name") ?: throw DescriptorException("metadata.name is required")
        val spec = root.child("spec") ?: throw DescriptorException("spec is required")
        val match = spec.child("match") ?: throw DescriptorException("spec.match is required")

        return ResourceDescriptor(
            name = name,
            match = KindMatch(
                group = match.text("group") ?: throw DescriptorException("spec.match.group is required, use \"\" for the core group"),
                kind = match.text("kind") ?: throw DescriptorException("spec.match.kind is required"),
            ),
            aliases = spec.list("aliases").map { it.primitive("spec.aliases") },
            columns = spec.list("columns").mapIndexed { index, element -> column(element.obj("spec.columns[$index]"), index) },
            health = health(spec.child("health")),
            relations = spec.list("relations").mapIndexed { index, element -> relation(element.obj("spec.relations[$index]"), index) },
            drill = spec.text("drill")?.let(::drill),
            actions = actions(spec.list("actions")),
        )
    }

    fun condition(json: JsonObject, where: String): Condition {
        json["allOf"]?.let { all ->
            return Condition.AllOf(all.array("$where.allOf").mapIndexed { i, c -> condition(c.obj("$where.allOf[$i]"), "$where.allOf[$i]") })
        }
        json["anyOf"]?.let { any ->
            return Condition.AnyOf(any.array("$where.anyOf").mapIndexed { i, c -> condition(c.obj("$where.anyOf[$i]"), "$where.anyOf[$i]") })
        }
        val path = path(json.text("path") ?: throw DescriptorException("$where.path is required"), "$where.path")
        return when {
            "equals" in json -> Condition.Equals(path, json.getValue("equals").primitive("$where.equals"))
            "notEquals" in json -> Condition.NotEquals(path, json.getValue("notEquals").primitive("$where.notEquals"))
            "exists" in json -> Condition.Exists(path, json.getValue("exists").primitive("$where.exists") == "true")
            "in" in json -> Condition.In(path, json.getValue("in").array("$where.in").map { it.primitive("$where.in") }.toSet())
            else -> throw DescriptorException("$where needs one of equals, notEquals, exists, in, allOf, anyOf")
        }
    }

    private fun column(json: JsonObject, index: Int): ColumnSpec {
        val where = "spec.columns[$index]"
        val format = json.text("as")?.let { value ->
            ColumnFormat.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: throw DescriptorException("$where.as is unknown: $value")
        } ?: ColumnFormat.TEXT
        return ColumnSpec(
            name = json.text("name") ?: throw DescriptorException("$where.name is required"),
            path = path(json.text("path") ?: throw DescriptorException("$where.path is required"), "$where.path"),
            format = format,
        )
    }

    private val healthKeys = mapOf(
        "suspended" to HealthState.SUSPENDED,
        "paused" to HealthState.SUSPENDED,
        "failed" to HealthState.FAILED,
        "progressing" to HealthState.PROGRESSING,
        "warning" to HealthState.WARNING,
        "healthy" to HealthState.HEALTHY,
    )

    private fun health(json: JsonObject?): List<HealthRule> {
        if (json == null) return emptyList()
        val rules = json.map { (key, value) ->
            val state = healthKeys[key] ?: throw DescriptorException("spec.health.$key is not a state. Use ${healthKeys.keys.joinToString()}")
            HealthRule(state, condition(value.obj("spec.health.$key"), "spec.health.$key"))
        }
        // Evaluation order is fixed, whatever the order in the file: the state that needs attention first wins.
        return rules.sortedByDescending { it.state.evaluationRank }
    }

    private val HealthState.evaluationRank: Int
        get() = when (this) {
            HealthState.SUSPENDED -> 5
            HealthState.FAILED -> 4
            HealthState.PROGRESSING -> 3
            HealthState.WARNING -> 2
            HealthState.HEALTHY -> 1
            HealthState.UNKNOWN -> 0
        }

    private fun relation(json: JsonObject, index: Int): RelationSpec {
        val where = "spec.relations[$index]"
        val ref = json.text("ref")?.let { path(it, "$where.ref") }
        val list = json.text("list")?.let { path(it, "$where.list") }
        if ((ref == null) == (list == null)) throw DescriptorException("$where needs exactly one of ref and list")
        return RelationSpec(json.text("name") ?: throw DescriptorException("$where.name is required"), ref, list)
    }

    private fun drill(value: String): DrillTarget = when (value) {
        "pods" -> DrillTarget.PodsBySelector
        "jobs" -> DrillTarget.OwnedJobs
        "managedObjects" -> DrillTarget.ManagedObjects
        "none" -> DrillTarget.None
        else -> throw DescriptorException("spec.drill is unknown: $value. Use pods, jobs, managedObjects or none")
    }

    private fun actions(elements: List<JsonElement>): List<ActionSpec> {
        val actions = elements.mapIndexed { index, element ->
            val where = "spec.actions[$index]"
            val json = element.obj(where)
            val call = json.child("call") ?: throw DescriptorException("$where.call is required")
            val verb = call.text("verb")?.let { value ->
                ApiCallSpec.Verb.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                    ?: throw DescriptorException("$where.call.verb is unknown: $value. Use patch, create or delete")
            } ?: throw DescriptorException("$where.call.verb is required")
            val patchType = call.text("type")?.let { value ->
                ApiCallSpec.PatchType.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                    ?: throw DescriptorException("$where.call.type is unknown: $value. Use merge, json or strategic")
            }
            if (verb == ApiCallSpec.Verb.PATCH && patchType == null) throw DescriptorException("$where.call.type is required for a patch")
            val body = json["body"]
            if (verb != ApiCallSpec.Verb.DELETE && body == null) throw DescriptorException("$where.body is required for $verb")
            ActionSpec(
                id = json.text("id") ?: throw DescriptorException("$where.id is required"),
                label = json.text("label") ?: throw DescriptorException("$where.label is required"),
                call = ApiCallSpec(verb, patchType, call.text("subresource")),
                whenCondition = json.child("when")?.let { condition(it, "$where.when") },
                body = body,
            )
        }
        val duplicate = actions.groupBy { it.id }.entries.firstOrNull { it.value.size > 1 }
        if (duplicate != null) throw DescriptorException("spec.actions has the id ${duplicate.key} more than once")
        return actions
    }

    private fun path(expression: String, where: String): JsonPath = try {
        JsonPath.parse(expression)
    } catch (problem: JsonPathException) {
        throw DescriptorException("$where: ${problem.message}")
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray)?.toList() ?: emptyList()

    private fun JsonElement.obj(where: String): JsonObject = this as? JsonObject ?: throw DescriptorException("$where must be a mapping")

    private fun JsonElement.array(where: String): JsonArray = this as? JsonArray ?: throw DescriptorException("$where must be a list")

    private fun JsonElement.primitive(where: String): String =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: throw DescriptorException("$where must be a plain value")
}
