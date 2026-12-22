package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.descriptor.RelationReading
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.descriptor.SectionField
import io.github.johnnycube.pock8s.domain.descriptor.SectionReading
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * A call that is ready to be shown to the user and then sent.
 *
 * [request] is what goes to `ActionGuard`. It is derived from this rendered call: verb, target, subresource
 * and body content. The action's id and label play no part.
 */
data class PlannedCall(
    val verb: ApiCallSpec.Verb,
    val patchType: PatchType?,
    val target: GroupKind,
    val namespace: String?,
    /** The object the call acts on, or the name of the created object. Null for a create with `generateName`. */
    val name: String?,
    val subresource: String?,
    /** The rendered body as JSON text. Null for a delete. */
    val body: String?,
    val request: ActionRequest,
)

sealed interface PlanResult {
    data class Planned(val call: PlannedCall) : PlanResult

    /** The action cannot run on this object as it stands. Nothing half rendered ever reaches a cluster. */
    data class Refused(val refusal: PlanRefusal) : PlanResult
}

/** Applies a descriptor to an object. Pure functions, no I/O. */
object DescriptorEngine {
    /** One cell per column. A missing value gives an empty cell, never an error. */
    fun cells(descriptor: ResourceDescriptor, obj: ObjectDocument): List<String> = cells(descriptor, obj, VisitBudget())

    private fun cells(descriptor: ResourceDescriptor, obj: ObjectDocument, budget: VisitBudget): List<String> =
        descriptor.columns.map { it.path.firstText(obj.tree, budget).orEmpty() }

    /** The health the descriptor defines, or null when no rule matches and the generic tier decides. */
    fun health(descriptor: ResourceDescriptor, obj: ObjectDocument): HealthState? = health(descriptor, obj, VisitBudget())

    private fun health(descriptor: ResourceDescriptor, obj: ObjectDocument, budget: VisitBudget): HealthState? =
        descriptor.health.firstOrNull { it.condition.matches(obj.tree, budget) }?.state

    /** The actions that make sense for the object in its current state. */
    fun availableActions(descriptor: ResourceDescriptor, obj: ObjectDocument): List<ActionSpec> =
        availableActions(descriptor, obj, VisitBudget())

    private fun availableActions(descriptor: ResourceDescriptor, obj: ObjectDocument, budget: VisitBudget): List<ActionSpec> =
        descriptor.actions.filter { it.whenCondition?.matches(obj.tree, budget) ?: true }

    /**
     * Everything the descriptor reads from [obj] under one [VisitBudget]: cells, health, actions, sections and the
     * relations' references, as a detail shows them. Past the budget nothing is half read: the reading is empty and says
     * so.
     */
    fun read(descriptor: ResourceDescriptor, obj: ObjectDocument): ComfortReading {
        val budget = VisitBudget()
        return try {
            ComfortReading(
                cells = cells(descriptor, obj, budget),
                health = health(descriptor, obj, budget),
                actionIds = availableActions(descriptor, obj, budget).map { it.id },
                sections = descriptor.sections.map { section ->
                    SectionReading(
                        section.name,
                        section.entries.map {
                            SectionField(it.label, it.path.firstText(obj.tree, budget).orEmpty())
                        },
                    )
                },
                relations = descriptor.relations.map { relation(it, obj, budget) },
            )
        } catch (_: OverBudget) {
            ComfortReading(overBudget = true)
        }
    }

    /**
     * The references of [relation] in [obj]: its path costs node visits like any other; the entries it selects are read
     * up to [DescriptorLimits.MAX_RELATION_TARGETS] and counted beyond, so a list of 5,000 costs 50 readings. A kind is
     * one of the relation's own; the object's words only pick among them.
     */
    private fun relation(relation: RelationSpec, obj: ObjectDocument, budget: VisitBudget): RelationReading {
        val value = relation.source.path.first(obj.tree, budget)
        val entries: List<JsonElement> = when {
            value == null || value is JsonNull -> emptyList()
            relation.source is RelationSource.Ref -> listOf(value)
            value is JsonArray -> value
            // A list's place that holds one value is no list: one reference that cannot be read, not silence.
            else -> listOf(JsonNull)
        }
        val refs = entries.take(DescriptorLimits.MAX_RELATION_TARGETS).map { entry ->
            if (relation.source is RelationSource.FluxInventory) {
                RelationRefs.inventory(entry, relation.kinds)
            } else {
                RelationRefs.reference(entry, relation.kinds, obj.namespace)
            }
        }
        return RelationReading(relation.name, refs, total = entries.size)
    }

    /**
     * What a list row shows of [obj]: its cells and health under one [VisitBudget], nothing of the actions or sections,
     * which only a detail reads. Past the budget the reading is empty and says so.
     */
    fun readRow(descriptor: ResourceDescriptor, obj: ObjectDocument): ComfortReading {
        val budget = VisitBudget()
        return try {
            ComfortReading(cells = cells(descriptor, obj, budget), health = health(descriptor, obj, budget))
        } catch (_: OverBudget) {
            ComfortReading(overBudget = true)
        }
    }

    /**
     * The subtrees of an object a list row reads: the leading keys of the columns' and the health rules' paths. A drill's
     * entries, a section's or an action's paths are not among them: a Flux Kustomization's inventory alone would take a
     * row past [io.github.johnnycube.pock8s.domain.model.KeptFields.MAX_NODES] and leave it without its Ready column.
     */
    fun rowPaths(descriptor: ResourceDescriptor): Set<List<String>> = buildList {
        descriptor.columns.forEach { add(it.path) }
        descriptor.health.forEach { addAll(it.condition.paths) }
    }.map { it.leadingKeys }.toSet()

    /** The subtrees of an object all of the descriptor's paths read, a detail's included: each path's leading keys. */
    fun keptPaths(descriptor: ResourceDescriptor): Set<List<String>> = buildList {
        descriptor.columns.forEach { add(it.path) }
        descriptor.health.forEach { addAll(it.condition.paths) }
        descriptor.sections.forEach { section -> section.entries.forEach { add(it.path) } }
        descriptor.relations.forEach { add(it.source.path) }
        descriptor.actions.forEach { action -> action.whenCondition?.let { addAll(it.paths) } }
        when (val drill = descriptor.drill) {
            is DescriptorDrill.PodsByLabel -> add(drill.selector)
            is DescriptorDrill.Inventory -> add(drill.entries)
            else -> Unit
        }
    }.map { it.leadingKeys }.toSet()

    /**
     * Renders the call of [action] on [obj]. [now] is the wall clock as RFC 3339; the other template values
     * come from the object itself.
     */
    fun plan(descriptor: ResourceDescriptor, action: ActionSpec, obj: ObjectDocument, now: String): PlanResult {
        if (action !in descriptor.actions) return PlanResult.Refused(PlanRefusal.NO_SUCH_ACTION)
        if (obj.groupKind != descriptor.match) return PlanResult.Refused(PlanRefusal.OTHER_KIND)
        // Paths and bodies are written for the versions the descriptor names; another version's fields may differ.
        if (descriptor.versions.isNotEmpty() && obj.version !in descriptor.versions) return PlanResult.Refused(PlanRefusal.OTHER_VERSION)
        val name = obj.name ?: return PlanResult.Refused(PlanRefusal.NO_NAME)
        val values = buildMap {
            put(TemplateVariable.NOW, now)
            put(TemplateVariable.NAME, name)
            obj.namespace?.let { put(TemplateVariable.NAMESPACE, it) }
        }
        val body = try {
            action.body?.let { Templates.render(it, values) }
        } catch (missing: Templates.MissingVariable) {
            return PlanResult.Refused(if (missing.variable == TemplateVariable.NAMESPACE) PlanRefusal.NO_NAMESPACE else PlanRefusal.NO_NAME)
        }

        val call = action.call
        val created = if (call.verb == ApiCallSpec.Verb.CREATE) body as? JsonObject else null
        val createdMetadata = created?.get("metadata") as? JsonObject
        if (created != null) {
            val createdNamespace = (createdMetadata?.get("namespace") as? JsonPrimitive)?.content
            if (createdNamespace != null && createdNamespace != obj.namespace) {
                return PlanResult.Refused(PlanRefusal.NAMESPACE_CHANGED)
            }
        }
        val target = action.target?.groupKind ?: descriptor.match
        val callName = if (created != null) (createdMetadata?.get("name") as? JsonPrimitive)?.content else name
        // A descriptor's scale is never below T2: the tier of a scale comes from the reviewed kinds in `domain`, and a pack
        // could name a Deployment (M4-2 review M5).
        val scaleFloor = if (call.subresource == SCALE) RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T0_READ
        val floor = maxOf(action.risk ?: RiskTier.T0_READ, contentFloor(call, body), scaleFloor)
        val bodyText = body?.toString()

        val request = ActionRequest(
            verb = when (call.verb) {
                ApiCallSpec.Verb.PATCH -> if (call.subresource == SCALE) ActionVerb.SCALE else ActionVerb.PATCH
                ApiCallSpec.Verb.CREATE -> ActionVerb.CREATE
                ApiCallSpec.Verb.DELETE -> ActionVerb.DELETE
            },
            target = target,
            namespace = obj.namespace,
            names = listOfNotNull(callName),
            subresource = call.subresource,
            patchType = call.patchType,
            body = bodyText,
            replicas = if (call.subresource == SCALE) replicas(body) else null,
            minimumTier = floor,
        )
        return PlanResult.Planned(
            PlannedCall(call.verb, call.patchType, target, obj.namespace, callName, call.subresource, bodyText, request),
        )
    }

    /**
     * What the rendered content says about the risk, beyond the verb. Finalizers and owner references decide
     * whether a delete cascades or hangs, so touching them is wide whatever the verb looks like.
     */
    internal fun contentFloor(call: ApiCallSpec, body: JsonElement?): RiskTier {
        if (call.verb != ApiCallSpec.Verb.PATCH || body == null) return RiskTier.T0_READ
        val wide = when (call.patchType) {
            PatchType.JSON -> (body as? JsonArray).orEmpty().any { touchesProtectedMetadata(it as? JsonObject) }
            PatchType.MERGE -> mergeTouchesProtectedMetadata(body as? JsonObject)
            PatchType.STRATEGIC -> mergeTouchesProtectedMetadata(body as? JsonObject) || hasDirective(body)
            null -> true
        }
        return if (wide) RiskTier.T3_DESTRUCTIVE_WIDE else RiskTier.T0_READ
    }

    private fun touchesProtectedMetadata(operation: JsonObject?): Boolean {
        val op = (operation?.get("op") as? JsonPrimitive)?.content ?: return true
        val tokens = JsonPointer.decode((operation["path"] as? JsonPrimitive)?.content ?: return true) ?: return true
        if (op == "test") return false
        if (tokens.isEmpty()) return true
        if (tokens.first() != METADATA) return false
        return op == "remove" || op == "replace" || tokens.size == 1 || tokens[1] in PROTECTED_METADATA
    }

    private fun mergeTouchesProtectedMetadata(body: JsonObject?): Boolean {
        if (body == null) return true
        if (METADATA !in body) return false
        val metadata = body[METADATA] as? JsonObject ?: return true
        // Strategic merge spells list edits as `$deleteFromPrimitiveList/finalizers` and the like.
        return metadata.keys.any { key -> PROTECTED_METADATA.any { key == it || key.endsWith("/$it") } }
    }

    /** Strategic merge directives such as `$patch: replace` or `$retainKeys` can delete whole subtrees. */
    private fun hasDirective(element: JsonElement): Boolean = when (element) {
        is JsonObject -> element.any { (key, value) -> key.startsWith("$") || hasDirective(value) }
        is JsonArray -> element.any { hasDirective(it) }
        else -> false
    }

    private fun replicas(body: JsonElement?): Int? =
        (((body as? JsonObject)?.get("spec") as? JsonObject)?.get("replicas") as? JsonPrimitive)?.intOrNull

    private const val SCALE = "scale"
    private const val METADATA = "metadata"
    private val PROTECTED_METADATA = setOf("finalizers", "ownerReferences")
}
