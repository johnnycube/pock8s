package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind

/** Friction scales with reversibility and blast radius, never uniformly. Declared from low to high, so tiers compare. */
enum class RiskTier {
    /** List, describe, logs, events. */
    T0_READ,

    /** Reversible and limited to one object: scale, restart, cordon, suspend, reconcile. */
    T1_REVERSIBLE,

    /**
     * Destructive but small or self-healing: delete an owned pod, a job or an event, apply an edit to one namespaced
     * object, patch an object of a common kind.
     */
    T2_DESTRUCTIVE_SMALL,

    /** Destructive and wide or unrecoverable: every delete outside the small allow-list, any bulk delete, a patch of any other kind. */
    T3_DESTRUCTIVE_WIDE,
}

enum class ActionVerb(val isRead: Boolean = false) {
    LIST(isRead = true),
    GET(isRead = true),
    LOGS(isRead = true),
    EVENTS(isRead = true),
    SCALE,
    RESTART,
    CORDON,
    UNCORDON,
    SUSPEND,
    RESUME,
    RECONCILE,
    EXEC,
    PORT_FORWARD,
    APPLY,

    /** One declared patch, as a descriptor action issues it. */
    PATCH,

    /** One object created from a template, as a descriptor action issues it. */
    CREATE,
    DELETE,
    DRAIN,
}

/** The content type of a patch. Part of what a permit binds, because the same body means different things per type. */
enum class PatchType { MERGE, JSON, STRATEGIC }

/**
 * Everything the guard needs to classify one action and to bind a permit to it.
 *
 * The body is part of the request so that the permit can bind its hash. It is kept out of [toString],
 * because an apply of a Secret carries the secret values.
 */
data class ActionRequest(
    val verb: ActionVerb,
    val target: GroupKind,
    /** Null for a cluster-scoped object, or for a collection across all namespaces. */
    val namespace: String?,
    /** The objects the action touches. More than one is a bulk action. A write without names is a collection write. */
    val names: List<String> = emptyList(),
    val subresource: String? = null,
    val patchType: PatchType? = null,
    /** The exact request body that will be sent. */
    val body: String? = null,
    /**
     * True when a controller owns every object and will recreate it. Null when nobody looked: the classifier then
     * assumes no owner, the riskier answer, until the standard actions (M4-2) read it from the live object.
     */
    val ownedByController: Boolean? = null,
    /**
     * True when any object has finalizers. Deleting such an object can hang or cascade into external systems. Null when
     * nobody looked: the classifier then assumes finalizers, the riskier answer.
     */
    val hasFinalizers: Boolean? = null,
    /** Target replica count of a scale. The guard checks it against the body, which is what the server gets. */
    val replicas: Int? = null,
    /**
     * A floor set by whoever knows more about the content than the verb tells, for example the descriptor
     * engine after it looked at the rendered patch. It can raise the tier, never lower it.
     */
    val minimumTier: RiskTier = RiskTier.T0_READ,
) {
    val namespaced: Boolean get() = namespace != null

    val isBulk: Boolean get() = names.size > 1

    override fun toString(): String =
        "ActionRequest(verb=$verb, target=$target, namespace=$namespace, names=$names, subresource=$subresource, " +
            "patchType=$patchType, body=${if (body == null) "none" else "${body.length} chars"}, ownedByController=$ownedByController, " +
            "hasFinalizers=$hasFinalizers, replicas=$replicas, minimumTier=$minimumTier)"
}

object RiskClassifier {
    /**
     * The only deletes that count as small. Everything else is wide. An allow-list fails safe: a kind nobody
     * thought of, a CRD for example, gets the most friction instead of the least.
     */
    private val smallDeletes = setOf(
        GroupKind("batch", "Job"),
        GroupKind(GroupKind.CORE_GROUP, "Event"),
        GroupKind("events.k8s.io", "Event"),
    )

    /**
     * Kinds whose objects a patch changes in a known, limited way. A patch of any other kind, a CRD for example, can mean
     * anything its controller makes of it, so it is wide, like a delete of a kind outside [smallDeletes].
     */
    private val knownPatchKinds = setOf(
        GroupKind.DEPLOYMENT,
        GroupKind.STATEFUL_SET,
        GroupKind.DAEMON_SET,
        GroupKind.REPLICA_SET,
        GroupKind.JOB,
        GroupKind.CRON_JOB,
        GroupKind.POD,
        GroupKind.SERVICE,
        GroupKind.CONFIG_MAP,
        GroupKind.NODE,
    )

    /**
     * [production] matters for a scale, which can take a production service down: to zero, or to a count the request does
     * not name, and for an exec, which is the highest tier there. [execCountsAsWrite] is the cluster's choice for exec and port-forward (spec, "Production guard rails"):
     * when the user turned it off, they are reads there, without window and confirmation.
     */
    fun classify(request: ActionRequest, production: Boolean, execCountsAsWrite: Boolean = true): RiskTier =
        maxOf(baseTier(request, production, execCountsAsWrite), request.minimumTier)

    private fun baseTier(request: ActionRequest, production: Boolean, execCountsAsWrite: Boolean): RiskTier = when (request.verb) {
        ActionVerb.LIST, ActionVerb.GET, ActionVerb.LOGS, ActionVerb.EVENTS -> RiskTier.T0_READ

        ActionVerb.SCALE -> when {
            request.isBulk -> RiskTier.T2_DESTRUCTIVE_SMALL
            production && (request.replicas == null || request.replicas == 0) -> RiskTier.T2_DESTRUCTIVE_SMALL
            else -> RiskTier.T1_REVERSIBLE
        }

        // A shell can change anything the container can reach, a mounted volume or the cluster through its service
        // account, and nothing tells what it did. On production, or behind a write window, it is the highest tier: the
        // pod's name typed (M5-3; the spec names no tier, so the most careful one until the owner decides). Elsewhere it
        // opens at once, like a reversible write.
        ActionVerb.EXEC -> when {
            !execCountsAsWrite -> RiskTier.T0_READ
            production || request.isBulk -> RiskTier.T3_DESTRUCTIVE_WIDE
            else -> RiskTier.T1_REVERSIBLE
        }

        ActionVerb.PORT_FORWARD -> when {
            !execCountsAsWrite -> RiskTier.T0_READ
            request.isBulk -> RiskTier.T2_DESTRUCTIVE_SMALL
            else -> RiskTier.T1_REVERSIBLE
        }

        ActionVerb.RESTART, ActionVerb.CORDON, ActionVerb.UNCORDON,
        ActionVerb.SUSPEND, ActionVerb.RESUME, ActionVerb.RECONCILE,
        -> if (request.isBulk) RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T1_REVERSIBLE

        // A patch can be patched back, but nothing tells what it set before: a removed field, a changed image, a status
        // that fights the controller. So never less than T2, and T3 on a kind nobody looked at.
        ActionVerb.PATCH -> if (request.target in knownPatchKinds) RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T3_DESTRUCTIVE_WIDE

        ActionVerb.CREATE, ActionVerb.APPLY ->
            if (!request.namespaced || request.isBulk) RiskTier.T3_DESTRUCTIVE_WIDE else RiskTier.T2_DESTRUCTIVE_SMALL

        ActionVerb.DRAIN -> RiskTier.T3_DESTRUCTIVE_WIDE

        ActionVerb.DELETE -> deleteTier(request)
    }

    private fun deleteTier(request: ActionRequest): RiskTier {
        if (request.names.size != 1 || request.hasFinalizers != false) return RiskTier.T3_DESTRUCTIVE_WIDE
        val small = when (request.target) {
            GroupKind.POD -> request.ownedByController == true
            in smallDeletes -> true
            else -> false
        }
        return if (small) RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T3_DESTRUCTIVE_WIDE
    }
}
