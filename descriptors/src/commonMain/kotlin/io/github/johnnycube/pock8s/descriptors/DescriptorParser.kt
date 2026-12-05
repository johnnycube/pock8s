package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.guard.GroupKind
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A problem with a descriptor, with the field it concerns and, where the source allows, the line. */
internal class DescriptorException(val field: String?, val reason: String, val line: Int? = null) :
    IllegalArgumentException(listOfNotNull(line?.let { "line $it" }, field, reason).joinToString(": "))

/**
 * Reads a descriptor from its JSON tree and enforces every rule a descriptor must follow. A broken
 * descriptor never loads half way.
 */
internal object DescriptorParser {
    const val API_VERSION = "descriptors.pock8s.johnnycube.github.io/v1alpha1"
    const val KIND = "ResourceDescriptor"

    private val name = Regex("^[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?$")
    private val alias = Regex("^[a-z][a-z0-9-]{0,31}$")
    private val actionId = Regex("^[a-z][a-z0-9-]{0,62}$")
    private val version = Regex("^v[0-9]+((alpha|beta)[0-9]+)?$")
    private val jsonPatchOperations = setOf("add", "remove", "replace", "test")
    private const val MAX_LABEL = 64

    /** Counts conditions across the whole descriptor, so nesting cannot multiply the evaluation cost. */
    private class Budget(var conditions: Int = 0)

    fun parse(root: JsonObject, origin: DescriptorOrigin): ResourceDescriptor {
        checkDepth(root)
        val apiVersion = root.text("apiVersion")
        if (apiVersion != API_VERSION) fail("apiVersion", "must be $API_VERSION, found $apiVersion")
        if (root.text("kind") != KIND) fail("kind", "must be $KIND")
        val descriptorName = root.child("metadata")?.text("name") ?: fail("metadata.name", "is required")
        if (!name.matches(descriptorName)) fail("metadata.name", "must be a lower case DNS name")
        val spec = root.child("spec") ?: fail("spec", "is required")
        val match = match(spec.child("match") ?: fail("spec.match", "is required"))
        val budget = Budget()

        val aliases = spec.list("aliases", DescriptorLimits.MAX_ALIASES).mapIndexed { index, element ->
            element.primitive("spec.aliases[$index]").also {
                if (!alias.matches(it)) fail("spec.aliases[$index]", "must be one lower case word, for example ks")
            }
        }
        val actions = spec.list("actions", DescriptorLimits.MAX_ACTIONS)
        if (origin == DescriptorOrigin.USER && actions.isNotEmpty()) {
            fail("spec.actions", "imported descriptors are view-only until v1. Remove the actions")
        }

        return ResourceDescriptor(
            name = descriptorName,
            match = match,
            origin = origin,
            aliases = aliases,
            columns = spec.list("columns", DescriptorLimits.MAX_COLUMNS).mapIndexed { index, element ->
                column(element.obj("spec.columns[$index]"), "spec.columns[$index]")
            },
            health = health(spec.child("health"), budget),
            relations = spec.list("relations", DescriptorLimits.MAX_RELATIONS).mapIndexed { index, element ->
                relation(element.obj("spec.relations[$index]"), "spec.relations[$index]")
            },
            drill = spec["drill"]?.let(::drill),
            actions = actions(actions, match, budget),
        )
    }

    private fun match(json: JsonObject): GroupKind {
        val group = json.text("group") ?: fail("spec.match.group", "is required, use \"\" for the core group")
        val kind = json.text("kind") ?: fail("spec.match.kind", "is required")
        val match = GroupKind(group, kind)
        if (match == GroupKind.SECRET) {
            fail("spec.match", "descriptors for core Secrets are refused, so Secret contents never reach a descriptor")
        }
        return match
    }

    private fun condition(json: JsonObject, where: String, budget: Budget): Condition {
        if (++budget.conditions > DescriptorLimits.MAX_CONDITIONS) {
            fail(where, "more than ${DescriptorLimits.MAX_CONDITIONS} conditions in one descriptor")
        }
        json["allOf"]?.let { return Condition.AllOf(conditions(it, "$where.allOf", budget)) }
        json["anyOf"]?.let { return Condition.AnyOf(conditions(it, "$where.anyOf", budget)) }
        val path = path(json.text("path") ?: fail("$where.path", "is required"), "$where.path")
        return when {
            "equals" in json -> Condition.Equals(path, json.getValue("equals").primitive("$where.equals"))
            "notEquals" in json -> Condition.NotEquals(path, json.getValue("notEquals").primitive("$where.notEquals"))
            "exists" in json -> Condition.Exists(path, json.getValue("exists").primitive("$where.exists") == "true")
            "in" in json -> Condition.In(path, json.getValue("in").array("$where.in").map { it.primitive("$where.in") }.toSet())
            else -> fail(where, "needs one of equals, notEquals, exists, in, allOf, anyOf")
        }
    }

    private fun conditions(list: JsonElement, where: String, budget: Budget): List<Condition> =
        list.array(where).mapIndexed { index, element -> condition(element.obj("$where[$index]"), "$where[$index]", budget) }

    private fun column(json: JsonObject, where: String): ColumnSpec {
        val format = json.text("as")?.let { value ->
            ColumnFormat.entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: fail("$where.as", "is unknown: $value")
        } ?: ColumnFormat.TEXT
        return ColumnSpec(
            name = json.text("name") ?: fail("$where.name", "is required"),
            path = path(json.text("path") ?: fail("$where.path", "is required"), "$where.path"),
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

    private fun health(json: JsonObject?, budget: Budget): List<HealthRule> {
        if (json == null) return emptyList()
        val rules = json.map { (key, value) ->
            val state = healthKeys[key] ?: fail("spec.health.$key", "is not a state. Use ${healthKeys.keys.joinToString()}")
            HealthRule(state, condition(value.obj("spec.health.$key"), "spec.health.$key", budget))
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

    private fun relation(json: JsonObject, where: String): RelationSpec {
        val ref = json.text("ref")?.let { path(it, "$where.ref") }
        val list = json.text("list")?.let { path(it, "$where.list") }
        if ((ref == null) == (list == null)) fail(where, "needs exactly one of ref and list")
        return RelationSpec(json.text("name") ?: fail("$where.name", "is required"), ref, list)
    }

    private fun drill(value: JsonElement): DescriptorDrill {
        if (value is JsonPrimitive) {
            return when (val text = value.primitive("spec.drill")) {
                "pods" -> DescriptorDrill.Fixed(DrillTarget.PodsBySelector)
                "jobs" -> DescriptorDrill.Fixed(DrillTarget.OwnedJobs)
                "managedObjects" -> DescriptorDrill.Fixed(DrillTarget.ManagedObjects)
                "none" -> DescriptorDrill.Fixed(DrillTarget.None)
                else -> fail("spec.drill", "is unknown: $text. Use pods, jobs, managedObjects, none, or a mapping")
            }
        }
        val json = value.obj("spec.drill")
        if (json.size != 1) fail("spec.drill", "needs exactly one of podsByLabel, inventory, ownedBy")
        val (key, argument) = json.entries.single()
        return when (key) {
            "podsByLabel" -> DescriptorDrill.PodsByLabel(path(argument.primitive("spec.drill.podsByLabel"), "spec.drill.podsByLabel"))
            "inventory" -> DescriptorDrill.Inventory(path(argument.primitive("spec.drill.inventory"), "spec.drill.inventory"))
            "ownedBy" -> {
                val owned = argument.obj("spec.drill.ownedBy")
                DescriptorDrill.OwnedBy(
                    GroupKind(
                        owned.text("group") ?: fail("spec.drill.ownedBy.group", "is required"),
                        owned.text("kind") ?: fail("spec.drill.ownedBy.kind", "is required"),
                    ),
                )
            }
            else -> fail("spec.drill.$key", "is unknown. Use podsByLabel, inventory or ownedBy")
        }
    }

    private fun actions(elements: List<JsonElement>, match: GroupKind, budget: Budget): List<ActionSpec> {
        val actions = elements.mapIndexed { index, element ->
            action(element.obj("spec.actions[$index]"), "spec.actions[$index]", match, budget)
        }
        val duplicate = actions.groupBy { it.id }.entries.firstOrNull { it.value.size > 1 }
        if (duplicate != null) fail("spec.actions", "has the id ${duplicate.key} more than once")
        return actions
    }

    private fun action(json: JsonObject, where: String, match: GroupKind, budget: Budget): ActionSpec {
        val id = json.text("id") ?: fail("$where.id", "is required")
        if (!actionId.matches(id)) fail("$where.id", "must be a lower case word with dashes")
        val label = json.text("label")?.takeIf { it.isNotBlank() && it.length <= MAX_LABEL }
            ?: fail("$where.label", "is required, 1 to $MAX_LABEL characters")
        val call = json.child("call") ?: fail("$where.call", "is required")
        val verb = call.text("verb")?.let { value ->
            ApiCallSpec.Verb.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: fail("$where.call.verb", "is unknown: $value. Use patch, create or delete")
        } ?: fail("$where.call.verb", "is required")
        val patchType = call.text("type")?.let { value ->
            PatchType.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: fail("$where.call.type", "is unknown: $value. Use merge, json or strategic")
        }
        if (verb == ApiCallSpec.Verb.PATCH && patchType == null) fail("$where.call.type", "is required for a patch")
        if (verb != ApiCallSpec.Verb.PATCH && patchType != null) fail("$where.call.type", "is only allowed for a patch")
        val subresource = call.text("subresource")
        if (subresource != null) {
            if (subresource !in ApiCallSpec.ALLOWED_SUBRESOURCES) {
                fail("$where.call.subresource", "must be one of ${ApiCallSpec.ALLOWED_SUBRESOURCES.joinToString()}")
            }
            if (verb != ApiCallSpec.Verb.PATCH) fail("$where.call.subresource", "is only allowed for a patch")
        }
        val target = json.child("target")?.let { target(it, "$where.target") }
        when {
            verb == ApiCallSpec.Verb.CREATE && target == null -> fail("$where.target", "is required for a create")
            verb != ApiCallSpec.Verb.CREATE && target != null && target.groupKind != match ->
                fail("$where.target", "must be the matched kind $match, as a ${verb.name.lowercase()} acts on the object itself")
        }
        val risk = json.text("risk")?.let { value ->
            when (value.uppercase()) {
                "T1" -> RiskTier.T1_REVERSIBLE
                "T2" -> RiskTier.T2_DESTRUCTIVE_SMALL
                "T3" -> RiskTier.T3_DESTRUCTIVE_WIDE
                else -> fail("$where.risk", "must be T1, T2 or T3. It can raise the computed tier, never lower it")
            }
        }
        val body = json["body"]
        if (verb == ApiCallSpec.Verb.DELETE && body != null) fail("$where.body", "is not allowed for a delete")
        if (verb != ApiCallSpec.Verb.DELETE) {
            if (body == null) fail("$where.body", "is required for ${verb.name.lowercase()}")
            checkBody(body, verb, patchType, target, "$where.body")
        }
        return ActionSpec(
            id = id,
            label = label,
            call = ApiCallSpec(verb, patchType, subresource),
            whenCondition = json.child("when")?.let { condition(it, "$where.when", budget) },
            target = target,
            risk = risk,
            body = body,
        )
    }

    private fun target(json: JsonObject, where: String): TargetKind {
        val group = json.text("group") ?: fail("$where.group", "is required, use \"\" for the core group")
        val targetVersion = json.text("version") ?: fail("$where.version", "is required")
        if (!version.matches(targetVersion)) fail("$where.version", "is not an API version: $targetVersion")
        val kind = json.text("kind") ?: fail("$where.kind", "is required")
        val groupKind = GroupKind(group, kind)
        if (groupKind == GroupKind.SECRET) fail(where, "an action cannot write Secrets")
        return TargetKind(groupKind, targetVersion)
    }

    private fun checkBody(body: JsonElement, verb: ApiCallSpec.Verb, patchType: PatchType?, target: TargetKind?, where: String) {
        when {
            patchType == PatchType.JSON -> checkJsonPatch(body.array(where), where)
            verb == ApiCallSpec.Verb.CREATE -> {
                val json = body.obj(where)
                checkTemplate(json, where)
                val expected = target!!
                if (json.text("apiVersion") != expected.apiVersion) {
                    fail("$where.apiVersion", "must be ${expected.apiVersion}, as in target")
                }
                if (json.text("kind") != expected.groupKind.kind) fail("$where.kind", "must be ${expected.groupKind.kind}, as in target")
            }
            else -> checkTemplate(body.obj(where), where)
        }
    }

    private fun checkJsonPatch(operations: JsonArray, where: String) {
        if (operations.isEmpty() || operations.size > DescriptorLimits.MAX_JSON_PATCH_OPERATIONS) {
            fail(where, "needs 1 to ${DescriptorLimits.MAX_JSON_PATCH_OPERATIONS} operations")
        }
        operations.forEachIndexed { index, element ->
            val at = "$where[$index]"
            val operation = element.obj(at)
            val unknown = operation.keys - setOf("op", "path", "value")
            if (unknown.isNotEmpty()) fail(at, "has unsupported fields ${unknown.joinToString()}. Use op, path and value")
            val op = operation.text("op") ?: fail("$at.op", "is required")
            val path = operation.text("path") ?: fail("$at.path", "is required")
            // The location and the kind of change are what review approves. They must be literal.
            if (Templates.hasPlaceholder(op)) fail("$at.op", "cannot hold a placeholder")
            if (Templates.hasPlaceholder(path)) fail("$at.path", "cannot hold a placeholder")
            if (op !in jsonPatchOperations) fail("$at.op", "must be one of ${jsonPatchOperations.joinToString()}")
            if (JsonPointer.decode(path) == null) fail("$at.path", "is not a JSON pointer. Escape ~ as ~0 and / as ~1")
            val value = operation["value"]
            if (op == "remove" && value != null) fail("$at.value", "is not allowed for remove")
            if (op != "remove" && value == null) fail("$at.value", "is required for $op")
            value?.let { checkTemplate(it, "$at.value") }
        }
    }

    /** Placeholders only in string values, never in keys, and only the fixed variables. */
    private fun checkTemplate(element: JsonElement, where: String) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                if (Templates.hasPlaceholder(key)) fail("$where.$key", "placeholders are not allowed in keys")
                checkTemplate(value, "$where.$key")
            }
            is JsonArray -> element.forEachIndexed { index, value -> checkTemplate(value, "$where[$index]") }
            is JsonNull -> Unit
            is JsonPrimitive -> if (element.isString) Templates.checkValue(element.content, where)
        }
    }

    private fun path(expression: String, where: String): JsonPath {
        if (expression.length > DescriptorLimits.MAX_PATH_LENGTH) {
            fail(where, "is longer than ${DescriptorLimits.MAX_PATH_LENGTH} characters")
        }
        return try {
            JsonPath.parse(expression)
        } catch (problem: JsonPathException) {
            fail(where, problem.message ?: "is not a supported path")
        }
    }

    /** Iterative, so a tree too deep for recursion is reported instead of overflowing the stack. */
    private fun checkDepth(root: JsonElement) {
        val stack = ArrayDeque<Pair<JsonElement, Int>>()
        stack.addLast(root to 1)
        while (stack.isNotEmpty()) {
            val (element, depth) = stack.removeLast()
            if (depth > DescriptorLimits.MAX_DEPTH) fail(null, "is nested deeper than ${DescriptorLimits.MAX_DEPTH} levels")
            when (element) {
                is JsonObject -> element.values.forEach { stack.addLast(it to depth + 1) }
                is JsonArray -> element.forEach { stack.addLast(it to depth + 1) }
                else -> Unit
            }
        }
    }

    private fun fail(field: String?, reason: String): Nothing = throw DescriptorException(field, reason)

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.list(key: String, max: Int): List<JsonElement> {
        val list = (this[key] as? JsonArray)?.toList() ?: emptyList()
        if (list.size > max) fail("spec.$key", "has more than $max entries")
        return list
    }

    private fun JsonElement.obj(where: String): JsonObject = this as? JsonObject ?: fail(where, "must be a mapping")

    private fun JsonElement.array(where: String): JsonArray = this as? JsonArray ?: fail(where, "must be a list")

    private fun JsonElement.primitive(where: String): String =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: fail(where, "must be a plain value")
}
