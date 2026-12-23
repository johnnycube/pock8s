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
import kotlin.time.Clock
import kotlin.time.Instant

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

    /**
     * The health the descriptor defines, or null when no rule matches and the generic tier decides. A rule that compares a
     * time of the object with the clock ([Condition.Within]) compares it with [now].
     */
    fun health(descriptor: ResourceDescriptor, obj: ObjectDocument, now: Instant = Clock.System.now()): HealthState? =
        health(descriptor, obj, VisitBudget(), now)

    private fun health(descriptor: ResourceDescriptor, obj: ObjectDocument, budget: VisitBudget, now: Instant): HealthState? =
        descriptor.health.firstOrNull { it.condition.matches(obj.tree, budget, now) }?.state

    /** The actions that make sense for the object in its current state, at [now]. */
    fun availableActions(descriptor: ResourceDescriptor, obj: ObjectDocument, now: Instant = Clock.System.now()): List<ActionSpec> =
        availableActions(descriptor, obj, VisitBudget(), now)

    private fun availableActions(descriptor: ResourceDescriptor, obj: ObjectDocument, budget: VisitBudget, now: Instant): List<ActionSpec> =
        descriptor.actions.filter { it.whenCondition?.matches(obj.tree, budget, now) ?: true }

    /**
     * Everything the descriptor reads from [obj] under one [VisitBudget]: cells, health, actions, sections and the
     * relations' references, as a detail shows them, with the clock at [now]. Past the budget nothing is half read: the
     * reading is empty and says so.
     */
    fun read(descriptor: ResourceDescriptor, obj: ObjectDocument, now: Instant = Clock.System.now()): ComfortReading {
        val budget = VisitBudget()
        return try {
            ComfortReading(
                cells = cells(descriptor, obj, budget),
                health = health(descriptor, obj, budget, now),
                actionIds = availableActions(descriptor, obj, budget, now).map { it.id },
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
            relation.source is RelationSource.Ref || relation.source is RelationSource.ByName -> listOf(value)
            value is JsonArray -> value
            // A list's place that holds one value is no list: one reference that cannot be read, not silence.
            else -> listOf(JsonNull)
        }
        val refs = entries.take(DescriptorLimits.MAX_RELATION_TARGETS).map { entry ->
            when (relation.source) {
                is RelationSource.FluxInventory -> RelationRefs.inventory(entry, relation.kinds)
                is RelationSource.ByName -> RelationRefs.byName(entry, relation.kinds.single(), obj.namespace, relation.source.suffix)
                else -> RelationRefs.reference(entry, relation.kinds, obj.namespace, relation.defaultKind)
            }
        }
        return RelationReading(relation.name, refs, total = entries.size)
    }

    /**
     * What a list row shows of [obj]: its cells and health under one [VisitBudget], nothing of the actions or sections,
     * which only a detail reads, with the clock at [now]. Past the budget the reading is empty and says so.
     */
    fun readRow(descriptor: ResourceDescriptor, obj: ObjectDocument, now: Instant = Clock.System.now()): ComfortReading {
        val budget = VisitBudget()
        return try {
            ComfortReading(cells = cells(descriptor, obj, budget), health = health(descriptor, obj, budget, now))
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
     * Renders the call of [action] on [obj]. [now] is the wall clock as RFC 3339 and [stamp] the same time as 14 digits
     * ([stampOf]); the other template values come from the object itself. A created object must get a name, and one the
     * API server takes: a template that fills it with a value no name can hold (`now`'s colons) is refused, not sent.
     */
    fun plan(
        descriptor: ResourceDescriptor,
        action: ActionSpec,
        obj: ObjectDocument,
        now: String,
        stamp: String? = stampOf(now),
    ): PlanResult {
        if (action !in descriptor.actions) return PlanResult.Refused(PlanRefusal.NO_SUCH_ACTION)
        if (obj.groupKind != descriptor.match) return PlanResult.Refused(PlanRefusal.OTHER_KIND)
        // Paths and bodies are written for the versions the descriptor names; another version's fields may differ.
        if (descriptor.versions.isNotEmpty() && obj.version !in descriptor.versions) return PlanResult.Refused(PlanRefusal.OTHER_VERSION)
        val name = obj.name ?: return PlanResult.Refused(PlanRefusal.NO_NAME)
        val values = buildMap {
            put(TemplateVariable.NOW, now)
            stamp?.let { put(TemplateVariable.STAMP, it) }
            put(TemplateVariable.NAME, name)
            obj.namespace?.let { put(TemplateVariable.NAMESPACE, it) }
            obj.resourceVersion?.let { put(TemplateVariable.RESOURCE_VERSION, it) }
        }
        val body = try {
            action.body?.let { Templates.render(it, values) }
        } catch (missing: Templates.MissingVariable) {
            return PlanResult.Refused(
                when (missing.variable) {
                    TemplateVariable.NAMESPACE -> PlanRefusal.NO_NAMESPACE
                    TemplateVariable.NAME -> PlanRefusal.NO_NAME
                    TemplateVariable.RESOURCE_VERSION -> PlanRefusal.OBJECT_UNREADABLE
                    TemplateVariable.NOW, TemplateVariable.STAMP -> PlanRefusal.UNSUPPORTED_CALL
                },
            )
        }

        val call = action.call
        val created = if (call.verb == ApiCallSpec.Verb.CREATE) body as? JsonObject else null
        val createdMetadata = created?.get("metadata") as? JsonObject
        val clusterScoped = created != null && action.target?.clusterScoped == true
        if (created != null) {
            if (clusterScoped && createdMetadata != null && "namespace" in createdMetadata) {
                return PlanResult.Refused(PlanRefusal.NAMESPACE_ON_CLUSTER_KIND)
            }
            val createdNamespace = (createdMetadata?.get("namespace") as? JsonPrimitive)?.content
            if (createdNamespace != null && createdNamespace != obj.namespace) {
                return PlanResult.Refused(PlanRefusal.NAMESPACE_CHANGED)
            }
        }
        // A create of a kind the pack declares cluster-scoped goes out without a namespace; every other call in the object's.
        val callNamespace = if (clusterScoped) null else obj.namespace
        val target = action.target?.groupKind ?: descriptor.match
        val callName = if (created != null) (createdMetadata?.get("name") as? JsonPrimitive)?.content else name
        if (created != null) {
            // The guard binds a create's receipt to its name: one without (`generateName`) could never be confirmed.
            if (callName == null) return PlanResult.Refused(PlanRefusal.NO_NAME)
            if (!isObjectName(callName)) return PlanResult.Refused(PlanRefusal.INVALID_NAME)
        }
        // A descriptor's scale is never below T2: the tier of a scale comes from the reviewed kinds in `domain`, and a pack
        // could name a Deployment (M4-2 review M5).
        val scaleFloor = if (call.subresource == SCALE) RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T0_READ
        val floor = maxOf(action.risk ?: RiskTier.T0_READ, contentFloor(call, body), scaleFloor)
        // A patch carries the uid of the object it was rendered for, so the API server refuses one recreated under its
        // name since (409) and the preview shows it (0.5 A4a re-review). Added after the floor: it changes no tier.
        val sent = if (call.verb == ApiCallSpec.Verb.PATCH && call.subresource != SCALE) {
            val uid = obj.uid ?: return PlanResult.Refused(PlanRefusal.OBJECT_UNREADABLE)
            withUid(body, call.patchType, uid) ?: return PlanResult.Refused(PlanRefusal.UNSUPPORTED_CALL)
        } else {
            body
        }
        val bodyText = sent?.toString()

        val request = ActionRequest(
            verb = actionVerb(call),
            target = target,
            namespace = callNamespace,
            names = listOfNotNull(callName),
            subresource = call.subresource,
            patchType = call.patchType,
            body = bodyText,
            replicas = if (call.subresource == SCALE) replicas(body) else null,
            minimumTier = floor,
        )
        return PlanResult.Planned(
            PlannedCall(call.verb, call.patchType, target, callNamespace, callName, call.subresource, bodyText, request),
        )
    }

    /**
     * [body] bound to the object of [uid]: a merge or strategic patch sets `metadata.uid` (the server refuses a patch whose
     * uid is not the object's), a JSON patch begins with a `test` of `/metadata/uid`. Null for a body of another shape.
     */
    internal fun withUid(body: JsonElement?, patchType: PatchType?, uid: String): JsonElement? = when (patchType) {
        PatchType.MERGE, PatchType.STRATEGIC -> (body as? JsonObject)?.let { patch ->
            val metadata = when (val existing = patch[METADATA]) {
                null -> JsonObject(emptyMap())
                is JsonObject -> existing
                else -> return null
            }
            JsonObject(patch + (METADATA to JsonObject(metadata + (UID to JsonPrimitive(uid)))))
        }
        PatchType.JSON -> (body as? JsonArray)?.let { operations ->
            val test = JsonObject(
                mapOf(
                    "op" to JsonPrimitive("test"),
                    "path" to JsonPrimitive("/metadata/uid"),
                    "value" to JsonPrimitive(uid),
                ),
            )
            JsonArray(listOf(test) + operations)
        }
        null -> null
    }

    /** The verb the guard knows [call] as: a patch of `scale` is a scale. */
    internal fun actionVerb(call: ApiCallSpec): ActionVerb = when (call.verb) {
        ApiCallSpec.Verb.PATCH -> if (call.subresource == SCALE) ActionVerb.SCALE else ActionVerb.PATCH
        ApiCallSpec.Verb.CREATE -> ActionVerb.CREATE
        ApiCallSpec.Verb.DELETE -> ActionVerb.DELETE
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

    /**
     * [now] as 14 digits, `yyyyMMddHHmmss` in UTC, or null when [now] is no RFC 3339 time in whole seconds and UTC
     * (`2026-12-22T09:30:00Z`), as the runtime renders it.
     */
    fun stampOf(now: String): String? {
        if (now.length != UTC_SECONDS.length || !now.endsWith('Z')) return null
        val shape = now.indices.all { index -> if (UTC_SECONDS[index] == '0') now[index] in '0'..'9' else now[index] == UTC_SECONDS[index] }
        return if (shape) now.filter { it in '0'..'9' } else null
    }

    /** A DNS subdomain name, as the API server takes for most kinds: lower case letters, digits, `-` and `.`, at most 253. */
    internal fun isObjectName(name: String): Boolean {
        if (name.isEmpty() || name.length > MAX_NAME) return false
        if (!name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' }) return false
        return name.split('.').all { label -> label.isNotEmpty() && label.first() != '-' && label.last() != '-' }
    }

    private const val UTC_SECONDS = "0000-00-00T00:00:00Z"
    private const val MAX_NAME = 253
    private const val SCALE = "scale"
    private const val METADATA = "metadata"
    private val PROTECTED_METADATA = setOf("finalizers", "ownerReferences")
    private const val UID = "uid"
}
