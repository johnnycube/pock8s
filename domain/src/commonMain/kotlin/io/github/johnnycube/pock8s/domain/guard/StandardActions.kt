package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSyntax
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import kotlin.time.Instant

/**
 * What a standard action changes (spec, "The standard actions"). The domain says what changes and the gateway writes the
 * JSON, so the domain needs no JSON and the guard never has to read a body to know what a request does: the permit
 * binds this value, and the adapter renders exactly it.
 */
sealed interface StandardChange {
    /** `spec.template.metadata.annotations."kubectl.kubernetes.io/restartedAt"` set to [restartedAt] (RFC 3339). */
    data class Restart(val restartedAt: String) : StandardChange

    /** `spec.paused` of a Deployment: true pauses, false resumes (sent as `null`, as kubectl does). */
    data class Paused(val paused: Boolean) : StandardChange

    /** `spec.unschedulable` of a Node: true cordons, false uncordons (sent as `null`, as kubectl does). */
    data class Unschedulable(val unschedulable: Boolean) : StandardChange

    /** `spec.suspend` of a CronJob. */
    data class Suspended(val suspended: Boolean) : StandardChange

    /**
     * The pod template of ReplicaSet [replicaSet], which must carry [revision] and be controlled by the Deployment with
     * [deploymentUid] when the request goes out; the adapter reads it then and sends nothing otherwise.
     */
    data class UndoTo(val revision: Long, val replicaSet: String, val deploymentUid: String) : StandardChange

    /** A Job [jobName] from the template of the CronJob with [cronJobUid], read when the request goes out. */
    data class RunJob(val jobName: String, val cronJobUid: String) : StandardChange

    /** Keys of [field] set to a value, and keys removed. */
    data class Metadata(val field: MetadataField, val set: Map<String, String>, val remove: Set<String>) : StandardChange {
        // Annotation values can be long and are the user's text: the log line and a crash report name the keys only.
        override fun toString(): String = "Metadata($field, set=${set.keys}, remove=$remove)"
    }

    /**
     * A delete of [target] as `PrepareAction` read it: how it treats what the object owns ([propagation]), the [uid] it
     * must still have, so a recreated object is not deleted, and the facts its tier rests on: the kind of the controller
     * that owns it ([controller], null when none does) and whether it had finalizers.
     *
     * Only the domain makes one (private constructor and `copy`, internal factory): a fact that lowers a tier comes from
     * the object the domain read, never from a screen or an adapter (M4-2 review M2). An internal constructor would not
     * do: another module calls one through a type alias (review of 9 December 2026). A delete without it is wide.
     */
    @ConsistentCopyVisibility
    data class Delete private constructor(
        val target: ObjectRef,
        val propagation: Propagation,
        val uid: String,
        val controller: GroupKind?,
        val hasFinalizers: Boolean,
    ) : StandardChange {
        internal companion object {
            fun read(target: ObjectRef, propagation: Propagation, uid: String, controller: GroupKind?, hasFinalizers: Boolean): Delete =
                Delete(target, propagation, uid, controller, hasFinalizers)
        }
    }
}

/** The kind of change without its values, for a request's `toString`; spelled out, because main code does not reflect. */
internal fun StandardChange.kindName(): String = when (this) {
    is StandardChange.Restart -> "Restart"
    is StandardChange.Paused -> "Paused"
    is StandardChange.Unschedulable -> "Unschedulable"
    is StandardChange.Suspended -> "Suspended"
    is StandardChange.UndoTo -> "UndoTo"
    is StandardChange.RunJob -> "RunJob"
    is StandardChange.Metadata -> "Metadata"
    is StandardChange.Delete -> "Delete"
}

enum class MetadataField { LABELS, ANNOTATIONS }

/** `DeleteOptions.propagationPolicy`. Background is kubectl's default. */
enum class Propagation {
    /** The object goes now, what it owns after it. */
    BACKGROUND,

    /** What the object owns goes first; the object waits for it. */
    FOREGROUND,

    /** What the object owns stays, without an owner. */
    ORPHAN,
}

/**
 * The reviewed table of the standard actions: which verb may change what on which kinds. It is the only way a write gets
 * a tier below the one of a plain patch (spec, "The standard actions"; M4-4 security review): a verb with a row is
 * accepted only in the shape of its row, and nothing a descriptor declares can add a row. A row for a pack's action
 * ([PACK_PATCHES]: Flux reconcile, suspend, resume) comes with that pack's contract tests against the real operator and its
 * own review.
 */
object StandardActions {
    /** A verb, the kinds it acts on (null: every kind) and the changes it may carry. */
    class Row private constructor(val verb: ActionVerb, val kinds: Set<GroupKind>?, internal val accepts: (StandardChange) -> Boolean) {
        internal companion object {
            fun of(verb: ActionVerb, kinds: Set<GroupKind>?, accepts: (StandardChange) -> Boolean): Row = Row(verb, kinds, accepts)
        }
    }

    val ROWS: List<Row> = listOf(
        Row.of(ActionVerb.RESTART, setOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)) {
            it is StandardChange.Restart
        },
        Row.of(ActionVerb.PAUSE_ROLLOUT, setOf(GroupKind.DEPLOYMENT)) { it == StandardChange.Paused(true) },
        Row.of(ActionVerb.RESUME_ROLLOUT, setOf(GroupKind.DEPLOYMENT)) { it == StandardChange.Paused(false) },
        Row.of(ActionVerb.UNDO_ROLLOUT, setOf(GroupKind.DEPLOYMENT)) { it is StandardChange.UndoTo },
        Row.of(ActionVerb.CORDON, setOf(GroupKind.NODE)) { it == StandardChange.Unschedulable(true) },
        Row.of(ActionVerb.UNCORDON, setOf(GroupKind.NODE)) { it == StandardChange.Unschedulable(false) },
        Row.of(ActionVerb.SUSPEND, setOf(GroupKind.CRON_JOB)) { it == StandardChange.Suspended(true) },
        Row.of(ActionVerb.RESUME, setOf(GroupKind.CRON_JOB)) { it == StandardChange.Suspended(false) },
        Row.of(ActionVerb.RUN_NOW, setOf(GroupKind.CRON_JOB)) { it is StandardChange.RunJob },
        Row.of(ActionVerb.LABEL, null) { it is StandardChange.Metadata && it.field == MetadataField.LABELS },
        Row.of(ActionVerb.ANNOTATE, null) { it is StandardChange.Metadata && it.field == MetadataField.ANNOTATIONS },
    )

    private val byVerb = ROWS.associateBy { it.verb }

    /**
     * A built-in pack's patch whose exact bytes were reviewed (step A5b): a merge patch of the whole
     * object, never a subresource, of one namespaced object of [kinds], bound to the uid the domain read
     * ([ActionRequest.expectedUid]), whose body is [template] with `{uid}` that uid and `{now}` an RFC 3339 time in whole
     * seconds in UTC, as the descriptor engine renders `{{ now }}`. Byte for byte: another key, another order, a space, a
     * second object or another value is not this row. The domain reads no JSON, so the row compares the bytes.
     */
    class PackPatch private constructor(val pack: String, val action: String, val kinds: Set<GroupKind>, val template: String) {
        /** True when [request] is exactly this row's patch. */
        fun matches(request: ActionRequest): Boolean {
            val uid = request.expectedUid ?: return false
            val body = request.body ?: return false
            val shape = request.verb == ActionVerb.PATCH &&
                request.patchType == PatchType.MERGE &&
                request.subresource == null &&
                request.change == null &&
                !request.force &&
                request.namespace != null &&
                request.names.size == 1 &&
                request.target in kinds
            return shape && isUid(uid) && fits(body, template.replace(UID, uid))
        }

        /** [body] is [expected] with `{now}`, where it has one, a UTC time in whole seconds. No regular expression: plain text. */
        private fun fits(body: String, expected: String): Boolean {
            val at = expected.indexOf(NOW)
            if (at < 0) return body == expected
            val before = expected.substring(0, at)
            val after = expected.substring(at + NOW.length)
            return body.length == before.length + UTC_SECONDS_LENGTH + after.length &&
                body.startsWith(before) &&
                body.endsWith(after) &&
                isUtcSeconds(body.substring(at, at + UTC_SECONDS_LENGTH))
        }

        override fun toString(): String = "PackPatch($pack/$action)"

        internal companion object {
            const val UID = "{uid}"
            const val NOW = "{now}"

            fun of(pack: String, action: String, kinds: Set<GroupKind>, template: String): PackPatch =
                PackPatch(pack, action, kinds, template)
        }
    }

    /** The kinds of the Flux pack (`descriptors/packs/flux.yaml`) whose descriptors carry reconcile, suspend and resume. */
    val FLUX_KINDS: Set<GroupKind> = setOf(
        GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization"),
        GroupKind("helm.toolkit.fluxcd.io", "HelmRelease"),
        GroupKind("source.toolkit.fluxcd.io", "GitRepository"),
    )

    /**
     * The reviewed patches of the built-in packs: T2, below the T3 of any other patch of a custom kind.
     * Each was checked against the real operator: `FluxPackContractTest` holds the pack's rendered
     * calls to these rows and fails when they part, and `LivePacksTest` sends them to a live Flux and checks the effect.
     * A Flux controller reconciles when `reconcile.fluxcd.io/requestedAt` changes (as `flux reconcile` sets it) and stops
     * or starts reconciling with `spec.suspend` (as `flux suspend` and `flux resume` set it); neither changes what the
     * object asks for.
     */
    val PACK_PATCHES: List<PackPatch> = listOf(
        PackPatch.of(
            "flux",
            "reconcile",
            FLUX_KINDS,
            """{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"{now}"},"uid":"{uid}"}}""",
        ),
        PackPatch.of("flux", "suspend", FLUX_KINDS, """{"spec":{"suspend":true},"metadata":{"uid":"{uid}"}}"""),
        PackPatch.of("flux", "resume", FLUX_KINDS, """{"spec":{"suspend":false},"metadata":{"uid":"{uid}"}}"""),
    )

    /** The reviewed pack patch [request] is exactly, or null. */
    fun packPatch(request: ActionRequest): PackPatch? = PACK_PATCHES.firstOrNull { it.matches(request) }

    private const val MAX_UID = 64

    /** The shape of `{now}` as the descriptor engine renders it, RFC 3339 in UTC in whole seconds; `0` stands for a digit. */
    private const val UTC_SECONDS_SHAPE = "0000-00-00T00:00:00Z"
    private const val UTC_SECONDS_LENGTH = UTC_SECONDS_SHAPE.length

    /** A uid as the API server writes one: ASCII letters, digits and dashes (a UUID), so it stands in a body unescaped. */
    private fun isUid(uid: String): Boolean =
        uid.length in 1..MAX_UID && uid.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }

    /** `2026-12-22T09:30:00Z`: of [UTC_SECONDS_SHAPE] and a real time (no month 13, no minute 61). */
    private fun isUtcSeconds(text: String): Boolean {
        if (text.length != UTC_SECONDS_LENGTH) return false
        val shape = text.indices.all { i ->
            if (UTC_SECONDS_SHAPE[i] == '0') text[i] in '0'..'9' else text[i] == UTC_SECONDS_SHAPE[i]
        }
        return shape && runCatching { Instant.parse(text) }.isSuccess
    }

    /** An annotation value and a whole edit are bounded, so one edit cannot fill the object's 256 KiB of annotations. */
    const val MAX_ANNOTATION_EDIT_CHARS: Int = 64 * 1024

    /** Kubernetes object names that become label values (a Job's name does, in its pods' `job-name`) have at most 63. */
    const val MAX_JOB_NAME: Int = 63

    private val dnsLabel = Regex("[a-z0-9]([-a-z0-9]*[a-z0-9])?")

    /** True when [verb] names an action of the table rather than a patch, a create or a delete. */
    fun isReviewed(verb: ActionVerb): Boolean = verb in byVerb

    /**
     * Why [request] does not fit the table, or null when it does. A verb with a row must be in its row's shape; a
     * reconcile has none and is refused; a delete may carry only [StandardChange.Delete]; every other verb no change.
     */
    fun violation(request: ActionRequest): String? {
        val change = request.change
        val row = byVerb[request.verb]
        if (row == null) {
            return when {
                request.verb == ActionVerb.RECONCILE -> "No reviewed action reconciles; a reconcile is a patch of its kind"
                request.verb == ActionVerb.DELETE && change is StandardChange.Delete -> deleteViolation(request, change)
                request.verb == ActionVerb.DELETE && change == null -> null
                change != null -> "A ${request.verb.name.lowercase()} carries no standard change"
                else -> null
            }
        }
        return when {
            change == null || !row.accepts(change) -> "Not the reviewed change of ${request.verb.name.lowercase()}"
            row.kinds != null && request.target !in row.kinds -> "${request.verb.name.lowercase()} does not act on ${request.target}"
            request.names.size != 1 -> "A standard action names one object"
            request.body != null || request.patchType != null || request.subresource != null ->
                "A standard action carries its change, not a body of its own"
            change is StandardChange.RunJob && (request.namespace == null || !isJobName(change.jobName)) -> "Not a name for a Job"
            change is StandardChange.Metadata -> metadataViolation(change)
            else -> null
        }
    }

    /** A delete's change belongs to the one object it was read from, and carries nothing else. */
    private fun deleteViolation(request: ActionRequest, change: StandardChange.Delete): String? = when {
        request.names.size != 1 -> "A delete with its read facts names one object"
        change.target != ObjectRef(request.target, request.namespace, request.names.single()) -> "The delete was read for another object"
        request.body != null || request.patchType != null || request.subresource != null -> "A delete carries no body"
        else -> null
    }

    fun isJobName(name: String): Boolean = name.length <= MAX_JOB_NAME && dnsLabel.matches(name)

    private fun metadataViolation(change: StandardChange.Metadata): String? = when {
        change.set.isEmpty() && change.remove.isEmpty() -> "Nothing to change"
        change.set.keys.any { it in change.remove } -> "A key is both set and removed"
        (change.set.keys + change.remove).any { LabelSyntax.keyProblem(it) != null } -> "Not a valid key"
        // The app masks it on every kind; changing what nobody may see would be a blind write.
        (change.set.keys + change.remove).any { it == SecretMasking.LAST_APPLIED } -> "The last-applied configuration is not edited here"
        change.field == MetadataField.LABELS && change.set.values.any { LabelSyntax.valueProblem(it) != null } -> "Not a valid label value"
        change.field == MetadataField.ANNOTATIONS && change.set.values.any { '\n' in it || '\r' in it } -> "An annotation value is one line"
        change.set.entries.sumOf { it.key.length + it.value.length } + change.remove.sumOf { it.length } > MAX_ANNOTATION_EDIT_CHARS ->
            "The change is too long"
        else -> null
    }
}
