package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.rbac.MissingPermission

/**
 * The caps of a detail's relations (0.5 design, section 4): what one object can make the app read, whatever its
 * descriptor and its data say. The use case plans within them and the gateway refuses beyond them again.
 */
object RelationLimits {
    /** Relations of one descriptor, as the format allows. */
    const val MAX_RELATIONS: Int = 16

    /** Targets shown and looked up for one object, all relations together; more are counted, not shown. */
    const val MAX_TARGETS: Int = 50

    /** Reads for one object: one metadata-only list per kind and namespace. Targets past them are shown as not looked up. */
    const val MAX_READS: Int = 8

    /** Names one read lists when several are looked up in one namespace; a name not among them is not looked up. */
    const val PAGE: Int = 500

    /** Largest answer of one read the app takes; a larger one is not read and its targets are not looked up. */
    const val MAX_READ_BYTES: Int = 2 * 1024 * 1024
}

/** Why a target was shown without being looked up; each says so in its own words. */
enum class NotLookedUp {
    /** Past the reads one detail may make ([RelationLimits.MAX_READS]). */
    READS,

    /** Its namespace holds more than one page of names ([RelationLimits.PAGE]) and it was not among them. */
    PAGE,

    /** The answer of its read was larger than a lookup takes ([RelationLimits.MAX_READ_BYTES]). */
    SIZE,
}

/** What a metadata-only lookup ([io.github.johnnycube.pock8s.domain.port.ResourcePort.lookup]) found for one target. */
sealed interface LookupAnswer {
    data object Found : LookupAnswer

    /** Not there, or a kind the cluster does not serve. */
    data object NotFound : LookupAnswer

    data class Forbidden(val failure: KubeFailure.Forbidden) : LookupAnswer

    /** The read did not get an answer: no connection, a time-out, a server error. */
    data class Failed(val failure: KubeFailure) : LookupAnswer

    /** Not read, for the reason [why]. */
    data class NotLooked(val why: NotLookedUp) : LookupAnswer

    /**
     * Never sent: a name or namespace that is not a Kubernetes name, or a kind the cluster serves in namespaces named
     * without one.
     */
    data object Unreadable : LookupAnswer
}

/** How one target of a relation stands, as the detail shows it in place. */
sealed interface RelationState {
    /** The lookup runs. */
    data object Resolving : RelationState

    data object Found : RelationState

    data object Missing : RelationState

    /** The user may not list the target's kind there; [missing] carries the permission and its `kubectl auth can-i`. */
    data class Forbidden(val missing: MissingPermission) : RelationState

    data class Unreachable(val failure: KubeFailure) : RelationState

    /** Shown, not looked up, for the reason [why]. */
    data class Cut(val why: NotLookedUp) : RelationState

    /** The object names a kind the descriptor does not allow; [kind] is the object's word, untrusted. Never looked up. */
    data class NotAllowed(val kind: String) : RelationState

    /**
     * The object's entry is no reference of the relation's shape, names no Kubernetes name, or names a kind served in
     * namespaces without a namespace.
     */
    data object Unreadable : RelationState
}

/** One row of a relation: the object it names, when it names one the app may look up, and its [state]. */
data class RelationTarget(val ref: ObjectRef?, val state: RelationState)

/**
 * A relation of a detail: its [targets] in the object's order, and the [total] the object holds. Fewer targets than
 * [total] means the rest were past a cap; the screen says "[targets] of [total] shown".
 */
data class DescribedRelation(val name: String, val targets: List<RelationTarget>, val total: Int) {
    val shown: Int get() = targets.size
}
