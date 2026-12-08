package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
    data class Refused(val reason: String) : PlanResult
}

/** Applies a descriptor to an object. Pure functions, no I/O. */
object DescriptorEngine {
    /** One cell per column. A missing value gives an empty cell, never an error. */
    fun cells(descriptor: ResourceDescriptor, obj: ObjectDocument): List<String> =
        descriptor.columns.map { it.path.firstText(obj.tree).orEmpty() }

    /** The health the descriptor defines, or null when no rule matches and the generic tier decides. */
    fun health(descriptor: ResourceDescriptor, obj: ObjectDocument): HealthState? =
        descriptor.health.firstOrNull { it.condition.matches(obj.tree) }?.state

    /** The actions that make sense for the object in its current state. */
    fun availableActions(descriptor: ResourceDescriptor, obj: ObjectDocument): List<ActionSpec> =
        descriptor.actions.filter { it.whenCondition?.matches(obj.tree) ?: true }

    /**
     * Renders the call of [action] on [obj]. [now] is the wall clock as RFC 3339; the other template values
     * come from the object itself.
     */
    fun plan(descriptor: ResourceDescriptor, action: ActionSpec, obj: ObjectDocument, now: String): PlanResult {
        if (action !in descriptor.actions) return PlanResult.Refused("The action ${action.id} is not part of ${descriptor.name}")
        if (obj.groupKind != descriptor.match) return PlanResult.Refused("${descriptor.name} does not describe ${obj.groupKind}")
        val name = obj.name ?: return PlanResult.Refused("The object has no name")
        val values = buildMap {
            put(TemplateVariable.NOW, now)
            put(TemplateVariable.NAME, name)
            obj.namespace?.let { put(TemplateVariable.NAMESPACE, it) }
        }
        val body = try {
            action.body?.let { Templates.render(it, values) }
        } catch (missing: Templates.MissingVariable) {
            return PlanResult.Refused("The object has no ${missing.variable.key}")
        }

        val call = action.call
        val created = if (call.verb == ApiCallSpec.Verb.CREATE) body as? JsonObject else null
        val createdMetadata = created?.get("metadata") as? JsonObject
        if (created != null) {
            val createdNamespace = (createdMetadata?.get("namespace") as? JsonPrimitive)?.content
            if (createdNamespace != null && createdNamespace != obj.namespace) {
                return PlanResult.Refused("A created object stays in the namespace of ${obj.name}")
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
