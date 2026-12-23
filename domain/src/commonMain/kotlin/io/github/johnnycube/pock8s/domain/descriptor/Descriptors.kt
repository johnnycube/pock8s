package io.github.johnnycube.pock8s.domain.descriptor

import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Instant

// Descriptors as the domain sees them (0.5 design, section 2). The `descriptors` module is an adapter behind
// [DescriptorRuntime], the way the data modules are: its model, its paths and its JSON never leave it. YAML is read by the
// gateway behind [DescriptorTexts], the only module that knows the YAML reader. The domain gets neutral trees and data.

/**
 * Where a descriptor comes from. Only built-in packs, which are reviewed and contract tested, carry actions that can run.
 * A user descriptor's actions are kept as inert data: shown with their call, never planned (0.5 design, section 5).
 */
enum class DescriptorOrigin { BUILT_IN, USER }

/**
 * Why a descriptor did not load: [line] of its text where one is known, the [field] it concerns (`spec.columns[1].as`),
 * a [code] and its [args]. The words are the screen's (ui-kit renders each code from its strings), so the domain and the
 * engine hold no prose. An argument is a limit, a list of the format's own words, or a fragment of the text quoted with
 * at most 40 characters and every invisible character spelled out (`U+202E`); [field] holds the text's keys the same way.
 */
data class DescriptorProblem(val code: Code, val field: String? = null, val line: Int? = null, val args: List<String> = emptyList()) {
    init {
        require(args.size == code.arguments) { "$code takes ${code.arguments} arguments" }
    }

    /** Each code's words live in ui-kit's strings (`descriptor_problem_<code>`), with [arguments] placeholders. */
    enum class Code(val arguments: Int = 0) {
        // The text as a whole (the YAML reader, or JSON in tests).
        /** The text is larger than its limit in KiB (argument). */
        TEXT_TOO_LARGE(1),
        TEXT_INVALID_CHARACTER,
        YAML_SYNTAX,

        /** Deeper, larger or with more values made by aliases than a descriptor may be. */
        YAML_LIMIT,
        YAML_DUPLICATE_KEY,
        YAML_UNSUPPORTED,
        YAML_INVALID_VALUE,
        JSON_SYNTAX,
        DOCUMENT_NOT_MAPPING,

        /** Larger than its limit in KiB (argument) once read, aliases expanded. */
        TOO_LARGE_READ(1),

        /** Nested deeper than its limit (argument). */
        TOO_DEEP(1),
        COULD_NOT_READ,

        // Fields.
        REQUIRED,
        REQUIRED_GROUP,

        /** Must be the one value (argument). */
        MUST_BE(1),

        /** Must be the one value (first argument), found the quoted second. */
        MUST_BE_FOUND(2),
        NOT_DNS_NAME,

        /** Not an API group: a lower case DNS name, or `""` or `core` for the core group. */
        NOT_GROUP,

        /** Not a kind's name: letters and digits, starting with a letter. */
        NOT_KIND,

        /** A relation's `defaultKind` that is not one of its `kinds`. */
        NOT_A_DECLARED_KIND,

        /** A `byName` relation's `suffix` that is not the end of an object name. */
        NOT_NAME_SUFFIX,
        NOT_ALIAS,
        NOT_VERSION,
        NO_VERSIONS,

        /** Not a duration of whole seconds, minutes, hours or days, such as `360h` or `15d`. */
        NOT_DURATION,
        SECRET_MATCH,
        SECRET_TARGET,

        /** An action that would write a role, a binding or a service account: a kind that grants rights. */
        GRANTS_RIGHTS,

        /** An action that would write an admission webhook or policy, an APIService, a CRD or a CSR. */
        CONTROLS_THE_CLUSTER,

        /** A create of a kind declared cluster-scoped whose body names a namespace. */
        NAMESPACE_ON_CLUSTER_KIND,
        LIST_KIND,

        /** The key is not part of the format here; the argument lists the keys that are. */
        UNKNOWN_FIELD(1),

        /** The value is not one of the words (argument) the format takes here. */
        UNKNOWN_VALUE(1),
        ONE_PRIMARY,

        /** More conditions than the limit (argument) in one descriptor. */
        TOO_MANY_CONDITIONS(1),

        /** Exactly one of the keys (argument) is needed. */
        EXACTLY_ONE_OF(1),

        /** A path next to `allOf` or `anyOf` (argument). */
        PATH_NOT_WITH(1),

        /** Between the first and the second argument entries. */
        COUNT_RANGE(2),
        AT_LEAST_ONE,

        /** More entries than the limit (argument). */
        TOO_MANY(1),
        DUPLICATE,
        NOT_ACTION_ID,
        ONLY_FOR_PATCH,

        /** Required for the verb or operation (argument). */
        REQUIRED_FOR(1),

        /** Not allowed for the verb or operation (argument). */
        NOT_ALLOWED_FOR(1),

        /** A target other than the matched kind for the verb (argument). */
        TARGET_NOT_MATCH(1),
        RISK,

        /** Must be the target's value (argument). */
        AS_IN_TARGET(1),
        PLACEHOLDER_NOT_ALLOWED,
        NOT_JSON_POINTER,

        /** The quoted variable (first argument) is not one of the variables (second). */
        UNKNOWN_VARIABLE(2),
        MALFORMED_PLACEHOLDER,

        /** Longer than the limit (argument) in characters. */
        TOO_LONG(1),
        NOT_MAPPING,
        NOT_LIST,
        NOT_PLAIN,
        NOT_BOOLEAN,
        NAME_EMPTY,
        NAME_SPACES,
        NAME_HIDDEN_CHARACTERS,

        /** A name longer than the limit (argument). */
        NAME_TOO_LONG(1),

        // Paths.
        PATH_EMPTY,

        /** More wildcards (first argument) than allowed (second). */
        PATH_WILDCARDS(2),
        PATH_DESCENT,

        /** An unexpected character (first argument, quoted) at a position (second). */
        PATH_UNEXPECTED(2),
        PATH_EMPTY_KEY,
        PATH_MISSING_BRACKET,
        PATH_NESTED_FILTER,
        PATH_FILTER_FORM,
        PATH_SELECTOR,
        PATH_FILTER_AT,
        PATH_FILTER_FIELD,
        PATH_FILTER_NO_VALUE,
        PATH_FILTER_VALUE,
    }
}

/** A descriptor text and where it came from: [label] is the pack's or the file's name. */
class DescriptorSource(val origin: DescriptorOrigin, val label: String, val text: String) {
    override fun toString(): String = "DescriptorSource($origin, $label, ${text.length} characters)"
}

/**
 * One document of a descriptor text as a neutral tree. [lines] gives, by RFC 6901 JSON pointer (`""` the root,
 * `/spec/columns/1/as`), the line where the value's entry starts: for an entry of a mapping the line of its key, also
 * when the value is a block below it. A value that came from a YAML merge key has no line of its own.
 */
data class DescriptorTree(val content: FieldNode.Fields, val lines: Map<String, Int> = emptyMap())

/** A descriptor text read: its documents, or the one problem that kept the whole text from being read. */
sealed interface DescriptorTextReading {
    data class Read(val trees: List<DescriptorTree>) : DescriptorTextReading

    data class Refused(val problem: DescriptorProblem) : DescriptorTextReading
}

/**
 * Reads descriptor texts (YAML) into trees. App-scoped and pure: no session, no cluster, no I/O. The text never reaches
 * a problem's reason.
 */
fun interface DescriptorTexts {
    fun read(text: String): DescriptorTextReading
}

/** The built-in packs the app ships, in a fixed order. */
fun interface DescriptorPacks {
    fun sources(): List<DescriptorSource>
}

/** One document of a source handed to [DescriptorRuntime.load], or the problem that kept its whole text from being read. */
sealed interface SourcedTree {
    /** The pack's or the file's name. */
    val source: String

    /** [document] counts from 0 in its text. */
    data class Read(override val source: String, val document: Int, val tree: DescriptorTree) : SourcedTree

    data class Unreadable(override val source: String, val problem: DescriptorProblem) : SourcedTree
}

/**
 * The descriptor engine behind the domain: app-scoped, one for the app, because descriptors are not per cluster.
 * Selection is per cluster, through discovery ([ComfortCatalog.comfortFor], `ObserveKindComfort`).
 */
interface DescriptorRuntime {
    /** What is loaded: the descriptor in force per kind, every document that did not load, every conflict. */
    val catalog: StateFlow<ComfortCatalog>

    /** Parses every tree and replaces the catalog at once. User descriptors win over packs. */
    fun load(packs: List<SourcedTree>, user: List<SourcedTree>)

    /**
     * A load that did not finish: the catalog stays what it was, counted as a load and marked [ComfortCatalog.loadFailed],
     * so a list stops waiting for it and says why it shows the server's columns only (A2 review L6).
     */
    fun loadFailed()

    /**
     * The subtrees a list of [kind] must keep in its rows for the paths of the descriptor's columns and health rules: the
     * leading keys of each path, so `.status.conditions[?(@.type=="Ready")].status` keeps `status.conditions`. A drill's
     * entries, sections and actions are a detail's and are not kept. Empty for a core Secret and whenever
     * [ComfortCatalog.comfortFor] does not apply a descriptor to [kind] served at [servedVersion] (A1 review, M3: the
     * badge's verdict is the runtime's, so a broken or mismatched descriptor reads and runs nothing).
     */
    fun keep(kind: GroupKind, servedVersion: String): Set<ObjectPath>

    /**
     * Applies the descriptor of [kind] to one list row's [content]: its cells and health, read from the subtrees [keep]
     * names; no actions or sections, which a detail reads. A core Secret is read as its metadata only, without the
     * last-applied annotation. A reading that ran past the node budget is [ComfortReading.overBudget] with empty values;
     * nothing a descriptor contains can throw out of here.
     * [ComfortReading.Nothing] unless the descriptor applies at [servedVersion].
     */
    fun read(kind: GroupKind, servedVersion: String, content: FieldNode.Fields): ComfortReading

    /**
     * Applies the descriptor of [kind] to one object of a detail: everything [read] gives, and the actions whose `when`
     * holds, the sections and the relations' references, all under one node budget. [content] is the whole object as the
     * detail holds it, masked; a core Secret is read as its metadata only. A relation's references name only the kinds
     * the relation declares ([RelationRef]); nothing here reads the cluster. [ComfortReading.Nothing] unless the
     * descriptor applies at [servedVersion]; nothing a descriptor contains can throw out of here.
     */
    fun readObject(kind: GroupKind, servedVersion: String, content: FieldNode.Fields): ComfortReading

    /**
     * Renders the built-in action [actionId] of [kind] on [content] once, with [now] fixed. An imported descriptor's
     * action is inert and always [DescriptorPlan.Refused]; so is any action while the descriptor does not apply at
     * [servedVersion], and on an object whose own `apiVersion` is not one of the descriptor's versions.
     */
    fun plan(kind: GroupKind, servedVersion: String, actionId: String, content: FieldNode.Fields, now: Instant): DescriptorPlan
}

/** How a cell's text is meant: the descriptor's `as`. */
enum class CellFormat { TEXT, STATUS, FLAG, AGE, NUMBER }

/** A column a descriptor adds. [replaces] names a server column it moves to the wide set; [primary] feeds line one. */
data class ComfortColumn(val name: String, val format: CellFormat, val replaces: String? = null, val primary: Boolean = false)

/**
 * A built-in action as a screen may list it, with the one [call] it declares. The domain holds the call the runtime renders
 * to it: another verb, kind, subresource or patch type is refused ([PlanRefusal.NOT_DECLARED], 0.5 A4a review).
 */
data class ComfortAction(val id: String, val label: String, val call: DeclaredCall)

/**
 * The call an action declares, as its descriptor spells it: [verb] (a `patch` of `scale` is a [ActionVerb.SCALE]), the
 * [target] kind (the matched kind for a patch or a delete), the [subresource] and the [patchType]; for a create, whether
 * its descriptor declares the kind [clusterScoped].
 */
data class DeclaredCall(
    val verb: ActionVerb,
    val target: GroupKind,
    val subresource: String? = null,
    val patchType: PatchType? = null,
    val clusterScoped: Boolean = false,
)

/**
 * An imported descriptor's action: never run, shown with its exact [call] (verb, type, subresource, target and body
 * template, as one text) in the import review. It has no label: a label written by an attacker could mislead.
 */
data class InertActionView(val id: String, val call: String)

/** The descriptor in force for [kind]. [replacesBuiltIn] names the built-in descriptor a user descriptor replaces. */
data class ComfortEntry(
    val kind: GroupKind,
    val name: String,
    val origin: DescriptorOrigin,
    val source: String,
    /** The versions the descriptor was written for (`match.versions`); empty for any version. */
    val versions: Set<String> = emptySet(),
    val replacesBuiltIn: String? = null,
    val aliases: List<String> = emptyList(),
    val columns: List<ComfortColumn> = emptyList(),
    val sections: List<String> = emptyList(),
    /** The relations' names, in order. */
    val relations: List<String> = emptyList(),
    /** Where a tap on the kind's row leads, when the descriptor says; null for the generic rules. */
    val drill: DrillTarget? = null,
    val actions: List<ComfortAction> = emptyList(),
    val inertActions: List<InertActionView> = emptyList(),
)

/** A document that did not load. [name] and [kind] are set when the document got that far. */
data class BrokenDescriptor(
    val origin: DescriptorOrigin,
    val source: String,
    val document: Int?,
    val name: String?,
    val kind: GroupKind?,
    val problem: DescriptorProblem,
)

/** A second descriptor of the same origin for a kind: listed, not applied. */
data class ComfortConflict(val kind: GroupKind, val name: String, val origin: DescriptorOrigin, val source: String)

/** What a descriptor does for one kind in one cluster. */
sealed interface KindComfort {
    /** No descriptor: the generic view, without a notice. */
    data object None : KindComfort

    data class Applied(val entry: ComfortEntry) : KindComfort

    /** The descriptor did not load: the generic view, always with this problem shown. */
    data class Broken(val descriptor: BrokenDescriptor) : KindComfort

    /** The cluster serves [served], which the descriptor was not written for: the generic view with a notice. */
    data class Mismatch(val entry: ComfortEntry, val served: String) : KindComfort
}

/** The catalog of loaded descriptors, as plain data. */
data class ComfortCatalog(
    val entries: List<ComfortEntry> = emptyList(),
    val broken: List<BrokenDescriptor> = emptyList(),
    val conflicts: List<ComfortConflict> = emptyList(),
    /**
     * Counts the loads, from 1; 0 before the first. Two loads are never equal, so a change no entry shows (a health rule)
     * still reaches every list, whose memo of readings it drops, and a screen can tell "nothing loaded yet" from "no
     * descriptor" ([loaded]).
     */
    val revision: Int = 0,
    /** The last load did not finish; the entries are those of the load before it, none at start. */
    val loadFailed: Boolean = false,
) {
    val loaded: Boolean get() = revision > 0

    /**
     * The comfort of [kind] where the cluster serves it in [servedVersion], its preferred version. User over built-in
     * over generic, as for loaded descriptors; a broken user descriptor is not skipped for the built-in one, because the
     * user meant to replace it, and the problem must be seen. A descriptor with `match.versions` that does not name
     * [servedVersion] is a [KindComfort.Mismatch]: paths differ between versions.
     */
    fun comfortFor(kind: GroupKind, servedVersion: String): KindComfort {
        val entry = entries.firstOrNull { it.kind == kind }
        val userBroken = broken.firstOrNull { it.kind == kind && it.origin == DescriptorOrigin.USER }
        if (userBroken != null && entry?.origin != DescriptorOrigin.USER) return KindComfort.Broken(userBroken)
        if (entry != null) {
            return if (entry.versions.isEmpty() || servedVersion in entry.versions) {
                KindComfort.Applied(entry)
            } else {
                KindComfort.Mismatch(entry, servedVersion)
            }
        }
        val builtInBroken = broken.firstOrNull { it.kind == kind }
        return if (builtInBroken != null) KindComfort.Broken(builtInBroken) else KindComfort.None
    }

    companion object {
        val Empty: ComfortCatalog = ComfortCatalog()
    }
}

/** A section's value as read from one object; [value] is untrusted cluster text. */
data class SectionField(val label: String, val value: String)

data class SectionReading(val name: String, val entries: List<SectionField>)

/**
 * One reference a relation read from an object (0.5 design, section 4). The kind of a [Target] is always one the
 * relation declares, matched from the object's words, never taken from them.
 */
sealed interface RelationRef {
    /** An object to look up; [namespace] is null for a reference without one on an object without one. */
    data class Target(val kind: GroupKind, val namespace: String?, val name: String) : RelationRef

    /**
     * The object names a kind the relation does not declare: shown, never looked up. [kind] is the object's word,
     * untrusted, as `Kind.group` or `Kind`, at most [MAX_KIND_TEXT] characters.
     */
    data class NotAllowed(val kind: String) : RelationRef

    /** Not a reference of the relation's shape: no kind or name, a name or namespace that is no name, an ambiguous kind. */
    data object Unreadable : RelationRef

    companion object {
        const val MAX_KIND_TEXT: Int = 120
    }
}

/**
 * A relation as read from one object: its first [refs], at most a descriptor's cap, and the [total] the object holds, so
 * a screen can say "50 of 212". [total] 0 when the path gave nothing.
 */
data class RelationReading(val name: String, val refs: List<RelationRef>, val total: Int = refs.size)

/** What a descriptor reads from one object. Cell and section values are untrusted cluster text. */
data class ComfortReading(
    /** One per descriptor column, in order; empty text where the path gave nothing. */
    val cells: List<String> = emptyList(),
    /** The descriptor's health, or null when no rule matched and the generic verdict stands. */
    val health: HealthState? = null,
    /** The built-in actions whose `when` holds on this object, in order. */
    val actionIds: List<String> = emptyList(),
    val sections: List<SectionReading> = emptyList(),
    /** Read for a detail only ([DescriptorRuntime.readObject]); a list row reads none. */
    val relations: List<RelationReading> = emptyList(),
    /** The paths needed more node visits than one row may take: every value above is empty. */
    val overBudget: Boolean = false,
) {
    companion object {
        val Nothing: ComfortReading = ComfortReading()
    }
}

/**
 * The one call a built-in action makes, for the confirmation's Call block. Made only from the request ([of]), so what
 * the user confirms is what is sent: [body] is the request's body, byte for byte (A1 review, L6).
 */
class CallPreview private constructor(
    val verb: ActionVerb,
    val target: GroupKind,
    val namespace: String?,
    val name: String?,
    val subresource: String?,
    val patchType: PatchType?,
    val body: String?,
) {
    override fun equals(other: Any?): Boolean =
        other is CallPreview && listOf(verb, target, namespace, name, subresource, patchType, body) ==
            listOf(other.verb, other.target, other.namespace, other.name, other.subresource, other.patchType, other.body)

    override fun hashCode(): Int = listOf(verb, target, namespace, name, subresource, patchType, body).hashCode()

    override fun toString(): String = "CallPreview($verb $target $namespace/$name $subresource $patchType, ${body?.length ?: 0} characters)"

    companion object {
        /**
         * The longest body a call may have, in UTF-16 units: the confirmation shows a body of up to this many code points
         * whole, never cut, so `PrepareDescriptorAction` refuses a longer one ([PlanRefusal.BODY_TOO_LARGE]).
         */
        const val MAX_BODY_LENGTH: Int = 65_536

        fun of(request: ActionRequest): CallPreview = CallPreview(
            verb = request.verb,
            target = request.target,
            namespace = request.namespace,
            name = request.names.singleOrNull(),
            subresource = request.subresource,
            patchType = request.patchType,
            body = request.body,
        )
    }
}

sealed interface DescriptorPlan {
    /** [request] is what goes to the guard, rendered once; [preview] shows the same call, made from it. */
    data class Planned(val request: ActionRequest) : DescriptorPlan {
        val preview: CallPreview get() = CallPreview.of(request)
    }

    /** Nothing half rendered ever reaches a cluster. The refusal is a code; no text of the object or the file is in it. */
    data class Refused(val refusal: PlanRefusal) : DescriptorPlan
}

/**
 * Why a descriptor's action was not planned or prepared. The engine gives the first group; `PrepareDescriptorAction`
 * checks again what the engine handed over and gives the rest. Each code's words live in ui-kit's strings
 * (`descriptor_refusal_<code>`); none holds text of the object or the file.
 */
enum class PlanRefusal {
    /** No descriptor applies to the kind. */
    NO_DESCRIPTOR,

    /** The kind's descriptor is broken or written for other versions: the generic view is shown, and nothing of it runs. */
    NOT_IN_USE,

    /** The descriptor has no action of that id that can run (an imported descriptor's actions never can). */
    NO_SUCH_ACTION,
    OBJECT_UNREADABLE,

    /** The object is of another kind than the descriptor matches. */
    OTHER_KIND,

    /** The object's `apiVersion` is not one of the descriptor's `match.versions`. */
    OTHER_VERSION,
    NO_NAME,
    NO_NAMESPACE,

    /** A created object would leave the namespace of the object it was made from. */
    NAMESPACE_CHANGED,

    /** The object to create would have no valid name (a template filled with a value a name cannot hold). */
    INVALID_NAME,

    // Checked by the domain on what the engine handed over (0.5 design, section 5).

    /** The descriptor in force for the kind was imported: its actions are view-only and never run. */
    IMPORTED,

    /** The action's `when` does not hold on the object as the cluster holds it now. */
    NOT_OFFERED,

    /** The call would write a kind that grants rights or holds credentials: a role, a binding, a service account. */
    GRANTS_RIGHTS,

    /** The call does not act on the object the action was offered on: another kind, name or namespace. */
    NOT_THIS_OBJECT,

    /** Not one call a descriptor may make: a verb, subresource or patch type outside its rules. */
    UNSUPPORTED_CALL,

    /** The cluster does not serve the kind the call writes. */
    TARGET_NOT_SERVED,

    // Since the security review of 0.5 step A4a.

    /** The call would write an admission webhook or policy, an APIService, a CRD or a CSR: how the cluster works. */
    CONTROLS_THE_CLUSTER,

    /** The rendered call is not the one the action declares: another verb, kind, subresource or patch type. */
    NOT_DECLARED,

    /** The cluster serves the created kind cluster-scoped and the descriptor does not say so, or the other way round. */
    SCOPE_NOT_DECLARED,

    /** The object to create is of a cluster-scoped kind, and its body names a namespace. */
    NAMESPACE_ON_CLUSTER_KIND,

    /** The call would write a Secret, which no action may. */
    WRITES_A_SECRET,

    // Since the review of 0.5 step A4b.

    /** The rendered body is longer than the confirmation shows whole ([CallPreview.MAX_BODY_LENGTH]). */
    BODY_TOO_LARGE,
}
