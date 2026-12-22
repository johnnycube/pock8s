package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef

/** Friction scales with reversibility and blast radius, never uniformly. Declared from low to high, so tiers compare. */
enum class RiskTier {
    /** List, describe, logs, events. */
    T0_READ,

    /** Reversible and limited to one object: scale, restart, pause a rollout, cordon, suspend. */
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

    /** Rollout restart of a workload: a new pod template annotation, as `kubectl rollout restart` sets. */
    RESTART,

    /** `kubectl rollout pause` of a Deployment. */
    PAUSE_ROLLOUT,

    /** `kubectl rollout resume` of a Deployment. */
    RESUME_ROLLOUT,

    /** `kubectl rollout undo` of a Deployment to one revision. */
    UNDO_ROLLOUT,
    CORDON,
    UNCORDON,

    /** Suspend a CronJob. */
    SUSPEND,

    /** Resume a suspended CronJob. */
    RESUME,

    /** A Job created now from a CronJob's template, as `kubectl create job --from=cronjob/…`. */
    RUN_NOW,

    /** Labels set or removed with a merge patch of `metadata.labels`. */
    LABEL,

    /** Annotations set or removed with a merge patch of `metadata.annotations`. */
    ANNOTATE,

    /**
     * A reconcile verb. No row of the reviewed table names it, so the guard refuses it (spec, "The standard actions"): a
     * pack's reconcile is a patch, T2 only as a reviewed pack patch ([StandardActions.PACK_PATCHES]).
     */
    RECONCILE,
    EXEC,
    PORT_FORWARD,

    /** Server-side apply of a configuration with the field manager `pock8s` (manifests, M4-8). */
    APPLY,

    /**
     * An edited object written back whole (PUT) with the `resourceVersion` it was read at, so a concurrent change is a
     * conflict instead of being overwritten (YAML edit, M4-1).
     */
    UPDATE,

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
 *
 * Only `domain` attaches a [change] (M4-5 step A2): the constructor and `copy` are private, the public factory
 * ([invoke], called as `ActionRequest(…)`) has no change, and only `PrepareAction` builds a request with one
 * ([standard]). So a screen or an adapter cannot attach, swap or drop the change the domain read, by name, by position, by
 * `copy` or through a type alias: the compiler refuses each (`CapabilityFenceTest`). Reading a change is harmless.
 *
 * [force] takes over the fields other managers own on a server-side apply. Only `domain` sets it too ([edit]), after a
 * field-manager conflict, and the guard makes it T3 and refuses it on every other verb (M4-1).
 */
@ConsistentCopyVisibility
data class ActionRequest private constructor(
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
    /** Target replica count of a scale. The guard checks it against the body, which is what the server gets. */
    val replicas: Int? = null,
    /**
     * A floor set by whoever knows more about the content than the verb tells, for example the descriptor
     * engine after it looked at the rendered patch. It can raise the tier, never lower it.
     */
    val minimumTier: RiskTier = RiskTier.T0_READ,
    /**
     * What a standard action changes, in place of a body: the gateway writes the request from it, and the permit binds it.
     * Only the verbs of a row in [StandardActions] take one, and those take nothing else (no body, patch type or
     * subresource), so what the tier was decided for is exactly what goes out.
     */
    val change: StandardChange? = null,
    /** `force=true` on a server-side apply: take over the conflicting fields. Bound by the permit, T3. */
    val force: Boolean = false,
    /**
     * The uid of the object as the domain read it before the dry run, for a declared patch, scale or delete (0.5 A4a
     * review): the write channel sends nothing to an object of that name with another uid, one recreated since. A delete
     * carries it as the server's precondition, a patch or a scale reads the object right before the send. Bound by the
     * permit; only the domain sets it ([onObject]).
     */
    val expectedUid: String? = null,
) {
    val namespaced: Boolean get() = namespace != null

    val isBulk: Boolean get() = names.size > 1

    /** This request with other values, the change included: inside `domain` only, which alone attaches a change. */
    internal fun revised(
        verb: ActionVerb = this.verb,
        target: GroupKind = this.target,
        namespace: String? = this.namespace,
        names: List<String> = this.names,
        subresource: String? = this.subresource,
        patchType: PatchType? = this.patchType,
        body: String? = this.body,
        replicas: Int? = this.replicas,
        minimumTier: RiskTier = this.minimumTier,
        change: StandardChange? = this.change,
        force: Boolean = this.force,
    ): ActionRequest =
        ActionRequest(verb, target, namespace, names, subresource, patchType, body, replicas, minimumTier, change, force, expectedUid)

    /** This request bound to the object of uid [uid], as read: inside `domain` only (`PrepareDescriptorAction`). */
    internal fun onObject(uid: String): ActionRequest =
        ActionRequest(verb, target, namespace, names, subresource, patchType, body, replicas, minimumTier, change, force, uid)

    override fun toString(): String =
        "ActionRequest(verb=$verb, target=$target, namespace=$namespace, names=$names, subresource=$subresource, " +
            "patchType=$patchType, body=${if (body == null) "none" else "${body.length} chars"}, " +
            "replicas=$replicas, minimumTier=$minimumTier, change=${change?.kindName()}, force=$force" +
            (expectedUid?.let { ", expectedUid=$it" } ?: "") + ")"

    companion object {
        /** A request without a standard change: what every caller outside `domain` builds, as `ActionRequest(…)`. */
        operator fun invoke(
            verb: ActionVerb,
            target: GroupKind,
            namespace: String?,
            names: List<String> = emptyList(),
            subresource: String? = null,
            patchType: PatchType? = null,
            body: String? = null,
            replicas: Int? = null,
            minimumTier: RiskTier = RiskTier.T0_READ,
        ): ActionRequest = ActionRequest(verb, target, namespace, names, subresource, patchType, body, replicas, minimumTier, null)

        /** A standard action's request on one object: only `PrepareAction` builds one (`WriteGateArchitectureTest`). */
        internal fun standard(
            verb: ActionVerb,
            target: GroupKind,
            namespace: String?,
            name: String,
            change: StandardChange,
        ): ActionRequest =
            ActionRequest(verb, target, namespace, listOf(name), change = change)

        /**
         * The write of an edited object ([ActionVerb.UPDATE]) or of a configuration ([ActionVerb.APPLY]): one object,
         * the exact [body] the dry run sent and the permit binds, and the floor the domain set ([minimumTier]: T3 after
         * an overwrite of a concurrent change). Only the edit use cases build one, so a screen cannot set [force].
         */
        internal fun edit(
            verb: ActionVerb,
            target: GroupKind,
            namespace: String?,
            name: String,
            body: String,
            minimumTier: RiskTier,
            force: Boolean = false,
        ): ActionRequest = ActionRequest(verb, target, namespace, listOf(name), body = body, minimumTier = minimumTier, force = force)

        /**
         * A request with any [change], or none, for `domain-testing`'s fixtures: the tests that walk every row, and those
         * that show the guard and the gateway refuse a change that does not fit its row.
         */
        @SecondWriteAuthority
        fun forTests(
            verb: ActionVerb,
            target: GroupKind,
            namespace: String?,
            names: List<String> = emptyList(),
            subresource: String? = null,
            patchType: PatchType? = null,
            body: String? = null,
            change: StandardChange? = null,
            minimumTier: RiskTier = RiskTier.T0_READ,
            force: Boolean = false,
            replicas: Int? = null,
            expectedUid: String? = null,
        ): ActionRequest = ActionRequest(
            verb, target, namespace, names, subresource, patchType, body, replicas, minimumTier, change, force, expectedUid,
        )
    }
}

object RiskClassifier {
    private const val RBAC_GROUP = "rbac.authorization.k8s.io"
    private const val ADMISSION_GROUP = "admissionregistration.k8s.io"
    private const val FLOW_CONTROL_GROUP = "flowcontrol.apiserver.k8s.io"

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
     * Kinds whose edit hands out credentials or rights: a Secret's values, a ServiceAccount's tokens, a Role's or a
     * RoleBinding's grants. Never a common kind for an edit, whatever [knownPatchKinds] holds.
     */
    internal val privilegeKinds: Set<GroupKind> = setOf(
        GroupKind.SECRET,
        GroupKind(GroupKind.CORE_GROUP, "ServiceAccount"),
        GroupKind(RBAC_GROUP, "Role"),
        GroupKind(RBAC_GROUP, "RoleBinding"),
    )

    /**
     * Kinds that grant rights or hand out credentials to whoever holds them: RBAC's roles and bindings, cluster-wide or
     * not, and the ServiceAccount whose tokens act with them. A descriptor's action never writes one: the parser refuses
     * such a target or match with actions, the domain refuses to prepare one, and the guard refuses a declared patch or a
     * create of one ([ActionGuard], 0.5 design, section 5). Compared by group and kind; `core` and `""` are one group.
     */
    val grantKinds: Set<GroupKind> = setOf(
        GroupKind(GroupKind.CORE_GROUP, "ServiceAccount"),
        GroupKind(RBAC_GROUP, "Role"),
        GroupKind(RBAC_GROUP, "RoleBinding"),
        GroupKind(RBAC_GROUP, "ClusterRole"),
        GroupKind(RBAC_GROUP, "ClusterRoleBinding"),
    )

    /**
     * Kinds that change how the cluster itself works for everyone: an admission webhook or policy (any kind of
     * `admissionregistration.k8s.io`) sees or rewrites every write, an APIService serves a whole API group from wherever it
     * points, a CustomResourceDefinition defines a kind, a CertificateSigningRequest asks for a client certificate, a
     * FlowSchema or PriorityLevelConfiguration (`flowcontrol.apiserver.k8s.io`) decides whose requests the API server serves,
     * a PriorityClass whose pods are preempted, a RuntimeClass which runtime runs pods. A
     * descriptor's action never writes one: refused like [grantKinds], by the parser, the domain and the guard (0.5 A4a
     * review). The app's own standard actions and edits are tiered as before. Compared by group and kind.
     */
    fun controlsTheCluster(kind: GroupKind): Boolean =
        kind.group == ADMISSION_GROUP || kind.group == FLOW_CONTROL_GROUP || kind in clusterControlKinds

    private val clusterControlKinds: Set<GroupKind> = setOf(
        GroupKind("apiregistration.k8s.io", "APIService"),
        GroupKind("apiextensions.k8s.io", "CustomResourceDefinition"),
        GroupKind("certificates.k8s.io", "CertificateSigningRequest"),
        GroupKind("scheduling.k8s.io", "PriorityClass"),
        GroupKind("node.k8s.io", "RuntimeClass"),
    )

    /**
     * Kinds whose object runs pods. A created one runs as whatever ServiceAccount its template names, with that account's
     * rights, so a create of one is wide like a create of a kind that grants rights (0.5 A4a review).
     */
    private val workloadKinds: Set<GroupKind> = setOf(
        GroupKind.POD,
        GroupKind.DEPLOYMENT,
        GroupKind.STATEFUL_SET,
        GroupKind.DAEMON_SET,
        GroupKind.REPLICA_SET,
        GroupKind.JOB,
        GroupKind.CRON_JOB,
    )

    /**
     * The subresource that carries what a controller observed. A patch of it fights the controller, which writes it again
     * on its next pass, and can tell every reader of the object something that is not so: wide whatever the kind (0.5
     * design, section 5).
     */
    const val STATUS_SUBRESOURCE: String = "status"

    /**
     * The tier of an edit of one namespaced object of [kind]: T2 for a common kind ([known]), T3 for any other and for the
     * [privilegeKinds], which stay T3 even if a later change made one of them a common kind for patches.
     */
    internal fun editKindTier(kind: GroupKind, known: Set<GroupKind> = knownPatchKinds): RiskTier =
        if (kind in privilegeKinds || kind !in known) RiskTier.T3_DESTRUCTIVE_WIDE else RiskTier.T2_DESTRUCTIVE_SMALL

    /**
     * The controllers that recreate a pod they own as it was: the delete of such a pod is a restart of one replica. A pod
     * of any other controller (a Job, a KubeVirt VM, a Spark driver, a database operator) may be the only one of its kind,
     * or come back as something else, so its delete is wide, like any other (M4-2 review M1). Node-owned mirror pods are
     * left out: deleting one does nothing, and it is no reason for less friction.
     */
    val podReplacingControllers: Set<GroupKind> = setOf(GroupKind.REPLICA_SET, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)

    /**
     * Kinds whose `scale` subresource is the count of identical pods and nothing else. A custom kind's scale can mean
     * anything its operator makes of it (the instances of a database cluster, a ring's members), so a scale of one is
     * at least T2, like a patch of it (M4-2 review M5).
     */
    private val knownScaleKinds = setOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.REPLICA_SET)

    /**
     * [production] matters for a scale, which can take a production service down: to zero, or to a count the request does
     * not name, which then asks for the typed name as a wide delete does (M4-2 review L3), and for an exec or a port-forward,
     * which are the highest tier there. [execCountsAsWrite] is whether exec and port-forward are writes on the cluster
     * (spec, "Production guard rails"): when not, they are reads there, without window and confirmation. The guard passes
     * `ClusterProfile.execIsAWrite`, which is always true on a production cluster.
     */
    fun classify(request: ActionRequest, production: Boolean, execCountsAsWrite: Boolean = true): RiskTier =
        maxOf(baseTier(request, production, execCountsAsWrite), request.minimumTier)

    private fun baseTier(request: ActionRequest, production: Boolean, execCountsAsWrite: Boolean): RiskTier = when (request.verb) {
        ActionVerb.LIST, ActionVerb.GET, ActionVerb.LOGS, ActionVerb.EVENTS -> RiskTier.T0_READ

        ActionVerb.SCALE -> when {
            production && (request.replicas == null || request.replicas == 0) -> RiskTier.T3_DESTRUCTIVE_WIDE
            request.isBulk || request.target !in knownScaleKinds -> RiskTier.T2_DESTRUCTIVE_SMALL
            else -> RiskTier.T1_REVERSIBLE
        }

        // A shell can change anything the container can reach, a mounted volume or the cluster through its service
        // account, and nothing tells what it did. On production, or behind a write window, it is the highest tier, typed:
        // the guard asks for the container's name. Elsewhere it opens at
        // once, like a reversible write.
        ActionVerb.EXEC -> when {
            !execCountsAsWrite -> RiskTier.T0_READ
            production || request.isBulk -> RiskTier.T3_DESTRUCTIVE_WIDE
            else -> RiskTier.T1_REVERSIBLE
        }

        // A forward lets every app on the device reach the pod's port with the user's credentials: a database, an admin
        // UI, whatever listens there. So it is the tier of a shell (M5-4, the spec names none, pending the owner's
        // review): the pod's name typed on production or behind a window, a tap elsewhere.
        ActionVerb.PORT_FORWARD -> when {
            !execCountsAsWrite -> RiskTier.T0_READ
            production || request.isBulk -> RiskTier.T3_DESTRUCTIVE_WIDE
            else -> RiskTier.T1_REVERSIBLE
        }

        // Below a patch only as a row of the reviewed table has it; the guard refuses any other shape of these verbs.
        ActionVerb.RESTART, ActionVerb.PAUSE_ROLLOUT, ActionVerb.RESUME_ROLLOUT,
        ActionVerb.CORDON, ActionVerb.UNCORDON, ActionVerb.SUSPEND, ActionVerb.RESUME,
        -> if (request.isBulk) RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T1_REVERSIBLE

        // An undo replaces the running pod template; a manual job may send mail, migrate or bill, and cannot be undone.
        ActionVerb.UNDO_ROLLOUT, ActionVerb.RUN_NOW -> if (request.isBulk) RiskTier.T3_DESTRUCTIVE_WIDE else RiskTier.T2_DESTRUCTIVE_SMALL

        // No reviewed row: a reconcile is sent as a patch, tiered by its bytes (M4-4 security review).
        ActionVerb.RECONCILE -> RiskTier.T3_DESTRUCTIVE_WIDE

        // A patch can be patched back, but nothing tells what it set before: a removed field, a changed image, a status
        // that fights the controller. So never less than T2, and T3 on a kind nobody looked at. A label or annotation is
        // a patch too: a controller may act on one (an annotation is how Flux is told to reconcile).
        // A patch of `status` is wide on every kind, a Deployment's too: it fights the controller (0.5 design, section 5).
        // A custom kind's patch is small only as a reviewed pack patch has it, byte for byte (Flux reconcile, suspend and
        // resume, step A5b).
        ActionVerb.PATCH, ActionVerb.LABEL, ActionVerb.ANNOTATE -> when {
            request.subresource == STATUS_SUBRESOURCE -> RiskTier.T3_DESTRUCTIVE_WIDE
            request.target in knownPatchKinds -> RiskTier.T2_DESTRUCTIVE_SMALL
            StandardActions.packPatch(request) != null -> RiskTier.T2_DESTRUCTIVE_SMALL
            else -> RiskTier.T3_DESTRUCTIVE_WIDE
        }

        // A create is small only for one object of an ordinary kind in its namespace: a cluster-scoped object, several, one
        // that holds credentials or grants rights, or one that runs pods (as any ServiceAccount its template names) is wide
        // (0.5 design, section 5, and its A4a review; the guard refuses [grantKinds] and [controlsTheCluster]).
        ActionVerb.CREATE -> when {
            !request.namespaced || request.isBulk -> RiskTier.T3_DESTRUCTIVE_WIDE
            request.target in privilegeKinds || request.target in grantKinds -> RiskTier.T3_DESTRUCTIVE_WIDE
            request.target in workloadKinds || controlsTheCluster(request.target) -> RiskTier.T3_DESTRUCTIVE_WIDE
            else -> RiskTier.T2_DESTRUCTIVE_SMALL
        }

        // An edit or an apply is tiered like a patch of the same kind: it can change any field of
        // the object. T2 only for one namespaced object of a common kind; T3 for a custom kind, a cluster-scoped object,
        // several objects, the kinds that hold credentials or grant rights, and a takeover of other managers' fields.
        ActionVerb.UPDATE, ActionVerb.APPLY -> when {
            request.force || !request.namespaced || request.isBulk -> RiskTier.T3_DESTRUCTIVE_WIDE
            else -> editKindTier(request.target)
        }

        ActionVerb.DRAIN -> RiskTier.T3_DESTRUCTIVE_WIDE

        ActionVerb.DELETE -> deleteTier(request)
    }

    /**
     * Small only with the facts `PrepareAction` read from the object ([StandardChange.Delete], which nothing outside the
     * domain can make or change): one object, no finalizers, and a Job, an Event, or a pod that a ReplicaSet, a
     * StatefulSet or a DaemonSet controls. A delete without them (a descriptor's, a screen's own) is wide.
     */
    private fun deleteTier(request: ActionRequest): RiskTier {
        val read = request.change as? StandardChange.Delete ?: return RiskTier.T3_DESTRUCTIVE_WIDE
        if (request.names.size != 1 || read.hasFinalizers) return RiskTier.T3_DESTRUCTIVE_WIDE
        if (read.target != ObjectRef(request.target, request.namespace, request.names.single())) return RiskTier.T3_DESTRUCTIVE_WIDE
        val small = when (request.target) {
            GroupKind.POD -> read.controller in podReplacingControllers
            in smallDeletes -> true
            else -> false
        }
        return if (small) RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T3_DESTRUCTIVE_WIDE
    }
}
