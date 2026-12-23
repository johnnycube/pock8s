package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * A test on an object, written as plain data. There is no expression language to inject into. Every path counts its
 * node visits against the row's [VisitBudget]. [Within] and [NotWithin] compare a time of the object with [now], the
 * clock of the reading; every other condition ignores it.
 */
sealed class Condition {
    internal abstract fun matches(obj: JsonElement, budget: VisitBudget, now: Instant): Boolean

    /** Every path the condition reads, for the subtrees a list must keep. */
    internal abstract val paths: List<JsonPath>

    data class Equals(val path: JsonPath, val value: String) : Condition() {
        override fun matches(obj: JsonElement, budget: VisitBudget, now: Instant) = path.firstText(obj, budget) == value
        override val paths: List<JsonPath> get() = listOf(path)
    }

    /** Also true when the field is missing, so `suspend notEquals true` holds for absent fields. */
    data class NotEquals(val path: JsonPath, val value: String) : Condition() {
        override fun matches(obj: JsonElement, budget: VisitBudget, now: Instant) = path.firstText(obj, budget) != value
        override val paths: List<JsonPath> get() = listOf(path)
    }

    data class Exists(val path: JsonPath, val expected: Boolean) : Condition() {
        override fun matches(obj: JsonElement, budget: VisitBudget, now: Instant): Boolean {
            val found = path.first(obj, budget)
            return (found != null && found !is JsonNull) == expected
        }
        override val paths: List<JsonPath> get() = listOf(path)
    }

    data class In(val path: JsonPath, val values: Set<String>) : Condition() {
        override fun matches(obj: JsonElement, budget: VisitBudget, now: Instant) = path.firstText(obj, budget) in values
        override val paths: List<JsonPath> get() = listOf(path)
    }

    /**
     * The time at [path], an RFC 3339 timestamp such as cert-manager's `status.notAfter`, is at most [duration] ahead of
     * the clock, or already past. False when the field is missing or no timestamp.
     */
    data class Within(val path: JsonPath, val duration: Duration) : Condition() {
        override fun matches(obj: JsonElement, budget: VisitBudget, now: Instant): Boolean =
            timeAt(path, obj, budget)?.let { it <= now + duration } ?: false
        override val paths: List<JsonPath> get() = listOf(path)
    }

    /** The opposite of [Within]: also true when the field is missing or no timestamp, as [NotEquals] is. */
    data class NotWithin(val path: JsonPath, val duration: Duration) : Condition() {
        override fun matches(obj: JsonElement, budget: VisitBudget, now: Instant): Boolean =
            timeAt(path, obj, budget)?.let { it > now + duration } ?: true
        override val paths: List<JsonPath> get() = listOf(path)
    }

    data class AllOf(val conditions: List<Condition>) : Condition() {
        override fun matches(obj: JsonElement, budget: VisitBudget, now: Instant) = conditions.all { it.matches(obj, budget, now) }
        override val paths: List<JsonPath> get() = conditions.flatMap { it.paths }
    }

    data class AnyOf(val conditions: List<Condition>) : Condition() {
        override fun matches(obj: JsonElement, budget: VisitBudget, now: Instant) = conditions.any { it.matches(obj, budget, now) }
        override val paths: List<JsonPath> get() = conditions.flatMap { it.paths }
    }
}

private fun timeAt(path: JsonPath, obj: JsonElement, budget: VisitBudget): Instant? =
    path.firstText(obj, budget)?.let { text -> runCatching { Instant.parse(text) }.getOrNull() }

enum class ColumnFormat { TEXT, STATUS, FLAG, AGE, NUMBER }

/**
 * A column a descriptor adds after the server's columns. [replaces] names a server column that moves to the wide set
 * instead of being dropped; [primary] marks the one column that feeds a row's first line (0.5 design, section 3).
 */
data class ColumnSpec(
    val name: String,
    val path: JsonPath,
    val format: ColumnFormat = ColumnFormat.TEXT,
    val replaces: String? = null,
    val primary: Boolean = false,
)

/** One labelled value of a detail section. */
data class SectionFieldSpec(val label: String, val path: JsonPath, val format: ColumnFormat = ColumnFormat.TEXT)

/** A named group of values on the detail's overview (0.5 design, section 4). */
data class SectionSpec(val name: String, val entries: List<SectionFieldSpec>)

data class HealthRule(val state: HealthState, val condition: Condition)

/**
 * Where a relation reads its references: one fixed shape each, never a free query (0.5 design, section 4). The path
 * selects the place; what a reference is, is the shape's.
 */
sealed interface RelationSource {
    val path: JsonPath

    /** One object reference: `kind` and `name`, optional `namespace` and `apiVersion`, as Flux's `sourceRef`. */
    data class Ref(override val path: JsonPath) : RelationSource

    /** A list of such references. */
    data class Refs(override val path: JsonPath) : RelationSource

    /**
     * One object's name alone, such as a cert-manager Certificate's `spec.secretName`: an object of the relation's one
     * declared kind, in the object's own namespace. With a [suffix], the name read and then that fixed text, as
     * CloudNativePG names a Cluster's Services and Secrets after it (`<cluster>-rw`, `<cluster>-app`), so
     * `byName: .metadata.name` with `suffix: -rw` names the Cluster's read-write Service. A whole number that is not
     * negative names the object its digits spell, as a Cilium endpoint's `status.identity.id` names its CiliumIdentity.
     */
    data class ByName(override val path: JsonPath, val suffix: String = "") : RelationSource

    /** Flux's inventory: entries whose `id` is `<namespace>_<name>_<group>_<kind>`. */
    data class FluxInventory(override val path: JsonPath) : RelationSource
}

/**
 * A link to other objects. [kinds] are the only kinds a reference may name: a kind read from the object that is not
 * among them is shown as not allowed and never looked up, so cluster data never chooses what the app reads.
 * [defaultKind], one of [kinds], is the kind of a reference that names none, as cert-manager reads an `issuerRef`
 * without a `kind` as an Issuer; without it such a reference is unreadable.
 */
data class RelationSpec(
    val name: String,
    val source: RelationSource,
    val kinds: List<GroupKind>,
    val defaultKind: GroupKind? = null,
)

/**
 * Where a tap on a row leads, with the parameters the domain's [DrillTarget] cannot carry yet.
 *
 * Unstable: once `DrillTarget` gains parameters in the domain, these variants map onto it and this type
 * goes away. Until then [target] is the coarse target the shared drill rules understand.
 */
sealed interface DescriptorDrill {
    val target: DrillTarget

    data class Fixed(override val target: DrillTarget) : DescriptorDrill

    /** Pods selected by the label map at [selector], for example `.spec.selector.matchLabels`. */
    data class PodsByLabel(val selector: JsonPath) : DescriptorDrill {
        override val target: DrillTarget get() = DrillTarget.PodsBySelector
    }

    /** The objects listed at [entries], for example `.status.inventory.entries` of a Flux Kustomization. */
    data class Inventory(val entries: JsonPath) : DescriptorDrill {
        override val target: DrillTarget get() = DrillTarget.ManagedObjects
    }

    /** Objects of kind [owned] whose controller owner reference points at the row. */
    data class OwnedBy(val owned: GroupKind) : DescriptorDrill {
        override val target: DrillTarget
            get() = if (owned == GroupKind("batch", "Job")) DrillTarget.OwnedJobs else DrillTarget.ManagedObjects
    }
}

/** The kind an action writes to. A created object must have exactly this `apiVersion` and `kind`. */
data class TargetKind(
    val groupKind: GroupKind,
    val version: String,
    /**
     * The descriptor's `scope: Cluster`: the kind to create is cluster-scoped, so the object is created without a namespace
     * and its body names none. The domain refuses the create when the cluster serves the kind with the other scope: the
     * scope of a write is the pack's, never discovery's alone (0.5 A4a review).
     */
    val clusterScoped: Boolean = false,
) {
    val apiVersion: String get() = if (groupKind.isCore) version else "${groupKind.group}/$version"
}

/**
 * The one API call an action may issue. The same declaration drives the RBAC check, the risk tier and the
 * preview the app shows before the call.
 */
data class ApiCallSpec(val verb: Verb, val patchType: PatchType? = null, val subresource: String? = null) {
    enum class Verb { PATCH, CREATE, DELETE }

    companion object {
        /** `scale` and `status` only. Other subresources (`exec`, `eviction`, `proxy`, ...) are not a descriptor's business. */
        val ALLOWED_SUBRESOURCES: Set<String> = setOf("scale", "status")
    }
}

/**
 * One action of a descriptor. Only the parser creates actions, so every action has passed its rules.
 *
 * [risk] is a floor the author may declare. It can raise the tier the guard computes from the rendered
 * call, never lower it. The id and the label play no part in the classification.
 */
class ActionSpec internal constructor(
    val id: String,
    val label: String,
    val call: ApiCallSpec,
    /** The action is offered only while this holds. Null means always. */
    val whenCondition: Condition?,
    /** Explicit for a create. A patch or a delete always targets the matched object. */
    val target: TargetKind?,
    val risk: RiskTier?,
    internal val body: JsonElement?,
) {
    /** The body template as JSON text, for the preview and for review. */
    val bodyTemplate: String? get() = body?.toString()

    override fun toString(): String = "ActionSpec(id=$id, call=$call, target=$target, risk=$risk)"
}

/**
 * An imported descriptor's action, kept as data that cannot run (0.5 design, section 5). The parser checks it by the
 * same rules as a built-in action, so its problems carry their lines, and keeps only its id and its exact [call] as one
 * text for the import review. It has no body, no label and no [ActionSpec]: [DescriptorEngine.plan] takes an
 * [ActionSpec] only, so the compiler keeps an inert action from ever being planned, and no code can turn one into a
 * request.
 */
class InertAction internal constructor(
    val id: String,
    /** Verb, patch type, subresource, target and body template, for example `PATCH merge: {"spec":{"suspend":true}}`. */
    val call: String,
) {
    override fun equals(other: Any?): Boolean = other is InertAction && other.id == id && other.call == call

    override fun hashCode(): Int = 31 * id.hashCode() + call.hashCode()

    override fun toString(): String = "InertAction($id)"
}

/**
 * Makes one kind more comfortable. Everything it adds is optional. Only [DescriptorLoader] creates one.
 *
 * Only a built-in descriptor has [actions]; an imported one has [inertActions] instead, never both.
 */
class ResourceDescriptor internal constructor(
    val name: String,
    val match: GroupKind,
    val origin: DescriptorOrigin,
    /** `match.versions`: the versions the paths were written for. Empty for any version. */
    val versions: Set<String> = emptySet(),
    val aliases: List<String> = emptyList(),
    val columns: List<ColumnSpec> = emptyList(),
    val health: List<HealthRule> = emptyList(),
    val relations: List<RelationSpec> = emptyList(),
    val sections: List<SectionSpec> = emptyList(),
    val drill: DescriptorDrill? = null,
    val actions: List<ActionSpec> = emptyList(),
    val inertActions: List<InertAction> = emptyList(),
) {
    init {
        require(origin == DescriptorOrigin.BUILT_IN || actions.isEmpty()) { "An imported descriptor's actions are inert" }
        require(origin == DescriptorOrigin.USER || inertActions.isEmpty()) { "A built-in descriptor's actions run" }
    }

    override fun toString(): String = "ResourceDescriptor($name for $match, $origin)"
}
