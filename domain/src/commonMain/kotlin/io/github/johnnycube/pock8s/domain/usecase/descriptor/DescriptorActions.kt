package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DeclaredCall
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPacks
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.DryRunReceipt
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.PreviewMark
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.CallPermission
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PreviewWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// A built-in pack's action, from the tap to the cluster (0.5 design, section 5; backlog M6-2): `PrepareDescriptorAction`
// renders the one call once, `PreviewDescriptorAction` plans it and dry-runs it, `RunDescriptorAction` sends it through
// `WriteGate`. One `ActionRequest` object travels all three steps; no step renders, copies or builds another, so the call
// the confirmation shows ([CallPreview], made from that request), the dry run and the send carry the same bytes.

/**
 * A built-in action rendered into its one call on one object, ready to be previewed. Only [PrepareDescriptorAction] makes
 * one: the constructor is private, the factory internal and it is no data class, so no code outside the domain makes one
 * with another request, object or cluster ([CapabilityFenceTest]). [request] is internal: a screen shows [call], made
 * from it.
 */
class PreparedDescriptorAction private constructor(
    /** The cluster the object was read on; the preview and the run refuse another. */
    val cluster: ClusterId,
    /** The object the action was offered on. */
    val obj: ObjectRef,
    /** The descriptor's name and the action's id and label, for the sheet's heading; data of a reviewed pack. */
    val descriptor: String,
    val actionId: String,
    val label: String,
    /**
     * What the request is allowed to do as RBAC asks it: the call's verb, its target's plural and its subresource, in the
     * namespace the call writes (none for a cluster-scoped create).
     */
    val permission: CallPermission,
    internal val request: ActionRequest,
    /** What the action log names as its origin: the pack, the descriptor and the action (0.5 step A4b). */
    internal val origin: String,
) {
    /** The one call, for the confirmation's Call block: made from [request], so what is shown is what is sent. */
    val call: CallPreview get() = CallPreview.of(request)

    override fun toString(): String = "PreparedDescriptorAction($descriptor/$actionId on ${obj.label}, ${request.verb})"

    internal companion object {
        fun of(
            cluster: ClusterId,
            obj: ObjectRef,
            entry: ComfortEntry,
            actionId: String,
            label: String,
            permission: CallPermission,
            request: ActionRequest,
            fingerprint: String,
        ): PreparedDescriptorAction =
            PreparedDescriptorAction(cluster, obj, entry.name, actionId, label, permission, request, originOf(entry, actionId, fingerprint))

        /**
         * `flux pack: flux-kustomization/suspend sha256:<64 hex digits>`: the pack's own words, never the object's, and the
         * SHA-256 of the pack's text, which names the exact descriptor that rendered the call (0.5 design, section 5).
         */
        fun originOf(entry: ComfortEntry, actionId: String, fingerprint: String): String =
            "${entry.source}: ${entry.name}/$actionId sha256:$fingerprint"
    }
}

sealed interface DescriptorActionPreparation {
    /** Preview [action] with [PreviewDescriptorAction], then confirm it on the sheet. */
    data class Ready(val action: PreparedDescriptorAction) : DescriptorActionPreparation

    /** Nothing was rendered that could be sent; the code says why. */
    data class Refused(val refusal: PlanRefusal) : DescriptorActionPreparation

    /** The object is not there any more. */
    data object Gone : DescriptorActionPreparation

    data class Failed(val failure: KubeFailure) : DescriptorActionPreparation
}

/**
 * The first step of a built-in pack's action (0.5 design, section 5): reads the object as the cluster holds it now, checks
 * that the descriptor in force for its kind is a built-in one that applies at the served version, that the action is one
 * of it and its `when` holds on the object now, and has the runtime render the one call once, with `now` and `stamp`
 * fixed here, in whole seconds.
 *
 * The domain does not take the runtime's word for the call. Whatever the engine handed over, a request is refused unless
 * it is the call the action declares (verb, kind, subresource, patch type) and one call a descriptor may make ([vetted]):
 * a patch (of the object or its `status`), a scale or a delete of exactly the object it was offered on, bound to the uid
 * read here so the channel sends nothing to an object recreated under its name since; or a create of one named object of
 * a kind the cluster serves, in the object's namespace, or in none when the descriptor declares the kind cluster-scoped and
 * the cluster serves it so; never of a kind that grants rights or changes how the cluster works; never with a standard
 * change. An imported descriptor's actions are refused before the runtime is asked: they are view-only (decided for 0.5).
 *
 * The tier is not decided here: the guard tiers the request (a patch of a custom kind, of `status`, a create of a
 * privileged or cluster-scoped kind are T3) and the descriptor's floor only raises it. Nothing is sent here.
 */
@Inject
class PrepareDescriptorAction(
    private val sessions: ClusterSessions,
    private val runtime: DescriptorRuntime,
    private val clock: Clock,
    private val packs: DescriptorPacks,
    private val sha256: Sha256,
) {
    /** The SHA-256 of each built-in pack's text by its label, for the action log's origin; the texts never change. */
    private val fingerprints: Map<String, String> by lazy {
        packs.sources().associate { it.label to DescriptorFileReader.hex(sha256.digest(it.text.encodeToByteArray())) }
    }

    suspend operator fun invoke(cluster: ClusterId, ref: ObjectRef, actionId: String): DescriptorActionPreparation {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return DescriptorActionPreparation.Failed(opened.failure)
        }
        val kinds = when (
            val discovered = withTimeoutOrNull(READ_WAIT) { session.discovery.current() }
        ) {
            is DiscoveryState.Ready -> discovered.catalog
            is DiscoveryState.Failed -> return DescriptorActionPreparation.Failed(discovered.failure)
            DiscoveryState.Loading, null -> return DescriptorActionPreparation.Failed(KubeFailure.Timeout)
        }
        val type = kinds.find(ref.kind) ?: return DescriptorActionPreparation.Failed(KubeFailure.UnknownKind(ref.kind.toString()))
        val version = type.gvk.version
        val entry = when (val comfort = runtime.catalog.value.comfortFor(type.groupKind, version)) {
            KindComfort.None -> return refused(PlanRefusal.NO_DESCRIPTOR)
            is KindComfort.Broken, is KindComfort.Mismatch -> return refused(PlanRefusal.NOT_IN_USE)
            is KindComfort.Applied -> comfort.entry
        }
        // An imported descriptor's actions are inert: refused here whatever the runtime would answer (0.5 design, section 5).
        if (entry.origin != DescriptorOrigin.BUILT_IN) return refused(PlanRefusal.IMPORTED)
        // A built-in descriptor comes from a pack the app ships, whose text it fingerprints for the action log. One from a
        // pack it cannot name is not run without its origin (A4b re-review): refused, never sent with a log line short.
        val fingerprint = fingerprints[entry.source] ?: return refused(PlanRefusal.NOT_IN_USE)
        val action = entry.actions.firstOrNull { it.id == actionId } ?: return refused(PlanRefusal.NO_SUCH_ACTION)
        val detail = when (val read = read(session, ref)) {
            is Read.Object -> read.detail
            Read.Gone -> return DescriptorActionPreparation.Gone
            is Read.Failed -> return DescriptorActionPreparation.Failed(read.failure)
        }
        val reading = runtime.readObject(type.groupKind, version, detail.content)
        if (reading.overBudget) return refused(PlanRefusal.OBJECT_UNREADABLE)
        if (actionId !in reading.actionIds) return refused(PlanRefusal.NOT_OFFERED)
        val now = Instant.fromEpochSeconds(clock.now().epochSeconds)
        val planned = when (val plan = runtime.plan(type.groupKind, version, actionId, detail.content, now)) {
            is DescriptorPlan.Refused -> return refused(plan.refusal)
            is DescriptorPlan.Planned -> plan.request
        }
        return when (val vetted = vetted(planned, action.call, ref, detail.uid, kinds)) {
            is Vetted.Refused -> refused(vetted.refusal)
            is Vetted.Call -> DescriptorActionPreparation.Ready(
                PreparedDescriptorAction.of(
                    cluster,
                    ref,
                    entry,
                    action.id,
                    action.label,
                    ActionPermissions.of(CallPreview.of(vetted.request), vetted.target),
                    vetted.request,
                    fingerprint,
                ),
            )
        }
    }

    private sealed interface Read {
        data class Object(val detail: ObjectDetail) : Read

        data object Gone : Read

        data class Failed(val failure: KubeFailure) : Read
    }

    private suspend fun read(session: ClusterSession, ref: ObjectRef): Read {
        val state = withTimeoutOrNull(READ_WAIT) { session.resources.observe(ref).first { it !is ObjectState.Loading } }
            ?: return Read.Failed(KubeFailure.Timeout)
        return when (state) {
            is ObjectState.Ready -> Read.Object(state.detail)
            is ObjectState.Deleted -> Read.Gone
            is ObjectState.Forbidden -> Read.Failed(state.failure)
            is ObjectState.Unreachable -> Read.Failed(state.cause)
            is ObjectState.Failed -> Read.Failed(state.failure)
            ObjectState.Loading -> Read.Failed(KubeFailure.Timeout)
        }
    }

    private sealed interface Vetted {
        /** [request] is what goes out; [target] the type discovery serves for its kind. */
        data class Call(val request: ActionRequest, val target: ResourceType) : Vetted

        data class Refused(val refusal: PlanRefusal) : Vetted
    }

    /**
     * [planned] as one call a descriptor may make on [ref], or why not. The engine's rules again, on what it handed over:
     * the runtime is an adapter, and a fault or a hostile descriptor there must not reach the guard as another write.
     */
    private fun vetted(planned: ActionRequest, declared: DeclaredCall, ref: ObjectRef, uid: String, kinds: KindCatalog): Vetted {
        if (planned.change != null || planned.force || planned.expectedUid != null || planned.verb !in CALL_VERBS) {
            return Vetted.Refused(PlanRefusal.UNSUPPORTED_CALL)
        }
        // The confirmation shows the body whole (`CallBlock`): one it could not show whole is never sent.
        if ((planned.body?.length ?: 0) > CallPreview.MAX_BODY_LENGTH) return Vetted.Refused(PlanRefusal.BODY_TOO_LARGE)
        if (planned.target in RiskClassifier.grantKinds) return Vetted.Refused(PlanRefusal.GRANTS_RIGHTS)
        if (RiskClassifier.controlsTheCluster(planned.target)) return Vetted.Refused(PlanRefusal.CONTROLS_THE_CLUSTER)
        if (planned.target == GroupKind.SECRET) return Vetted.Refused(PlanRefusal.WRITES_A_SECRET)
        val asDeclared = planned.verb == declared.verb &&
            planned.target == declared.target &&
            planned.subresource == declared.subresource &&
            planned.patchType == declared.patchType
        if (!asDeclared) return Vetted.Refused(PlanRefusal.NOT_DECLARED)
        if (planned.verb == ActionVerb.CREATE) return vettedCreate(planned, declared, ref, kinds)
        val onTheObject = planned.target == ref.kind && planned.namespace == ref.namespace && planned.names == listOf(ref.name)
        if (!onTheObject) return Vetted.Refused(PlanRefusal.NOT_THIS_OBJECT)
        val shape = when (planned.verb) {
            ActionVerb.PATCH ->
                planned.patchType != null && planned.body != null &&
                    (planned.subresource == null || planned.subresource == RiskClassifier.STATUS_SUBRESOURCE)
            ActionVerb.SCALE -> planned.subresource == SCALE && planned.body != null
            else -> planned.subresource == null && planned.patchType == null && planned.body == null
        }
        if (!shape) return Vetted.Refused(PlanRefusal.UNSUPPORTED_CALL)
        // A patch carries the uid it was rendered for, which the server checks (0.5 A4a re-review); the domain reads no
        // JSON, so it looks for the uid as a JSON string in the bytes. The channel reads the object before the send too.
        if (planned.verb == ActionVerb.PATCH && planned.body?.contains("\"$uid\"") != true) {
            return Vetted.Refused(PlanRefusal.UNSUPPORTED_CALL)
        }
        val type = kinds.find(planned.target) ?: return Vetted.Refused(PlanRefusal.TARGET_NOT_SERVED)
        // Bound to the object read here: the channel sends nothing to one recreated under this name since.
        return Vetted.Call(planned.onObject(uid), type)
    }

    /**
     * A create of one named object, from a body, in the namespace of the object it was made from; without one only when
     * the descriptor declares the kind cluster-scoped and the cluster serves it so, and the guard tiers it as the
     * cluster-wide write it is (T3). Discovery alone never makes a create cluster-wide. The channel checks again that the
     * body creates this kind and name, in this namespace.
     */
    private fun vettedCreate(planned: ActionRequest, declared: DeclaredCall, ref: ObjectRef, kinds: KindCatalog): Vetted {
        if (planned.subresource != null || planned.patchType != null || planned.body == null) {
            return Vetted.Refused(PlanRefusal.UNSUPPORTED_CALL)
        }
        val name = planned.names.singleOrNull()
        if (name == null || !isObjectName(name)) return Vetted.Refused(PlanRefusal.INVALID_NAME)
        val type = kinds.find(planned.target) ?: return Vetted.Refused(PlanRefusal.TARGET_NOT_SERVED)
        return when {
            declared.clusterScoped == type.namespaced -> Vetted.Refused(PlanRefusal.SCOPE_NOT_DECLARED)
            !type.namespaced && planned.namespace != null -> Vetted.Refused(PlanRefusal.NAMESPACE_ON_CLUSTER_KIND)
            !type.namespaced -> Vetted.Call(planned, type)
            ref.namespace == null || planned.namespace != ref.namespace -> Vetted.Refused(PlanRefusal.NAMESPACE_CHANGED)
            else -> Vetted.Call(planned, type)
        }
    }

    private fun refused(refusal: PlanRefusal) = DescriptorActionPreparation.Refused(refusal)

    companion object {
        /** How long discovery and the object may take to arrive, as for a standard action. */
        val READ_WAIT: Duration = 10.seconds

        private const val SCALE = "scale"
        private val CALL_VERBS = setOf(ActionVerb.PATCH, ActionVerb.SCALE, ActionVerb.CREATE, ActionVerb.DELETE)
        private const val MAX_NAME = 253

        /** A DNS subdomain name, as the API server takes for most kinds: lower case letters, digits, `-` and `.`. */
        internal fun isObjectName(name: String): Boolean {
            if (name.isEmpty() || name.length > MAX_NAME) return false
            if (!name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' }) return false
            return name.split('.').all { label -> label.isNotEmpty() && label.first().isLetterOrDigit() && label.last().isLetterOrDigit() }
        }
    }
}

/** What the dry run of a prepared action gave: the confirmation to ask for, or why there is none. */
sealed interface DescriptorActionPreview {
    /**
     * The server accepted the dry run of exactly [action]'s request: confirm with [friction], on the sheet that shows
     * [PreparedDescriptorAction.call]. A create's confirmation carries [receipt], which binds the dry run's bytes;
     * a patch, a scale or a delete has none, and [mark] holds it to its dry run instead: [RunDescriptorAction] refuses it
     * after a lock or a trip to the background, or once it is older than a receipt may be (0.5 A4a review). [warnings]
     * are the server's, untrusted text. Only [PreviewDescriptorAction] makes one, so [RunDescriptorAction] sends what was
     * previewed.
     */
    class Ready private constructor(
        val action: PreparedDescriptorAction,
        /** The stored profile of the cluster, for the sheet's colour and code. */
        val cluster: ClusterProfile,
        val tier: RiskTier,
        val friction: Friction,
        val cancelDelay: Duration,
        val receipt: DryRunReceipt?,
        val warnings: List<String>,
        internal val mark: PreviewMark,
    ) : DescriptorActionPreview {
        override fun toString(): String = "Ready($action, $tier, $friction)"

        internal companion object {
            fun of(
                action: PreparedDescriptorAction,
                cluster: ClusterProfile,
                tier: RiskTier,
                friction: Friction,
                cancelDelay: Duration,
                receipt: DryRunReceipt?,
                warnings: List<String>,
                mark: PreviewMark,
            ): Ready = Ready(action, cluster, tier, friction, cancelDelay, receipt, warnings, mark)
        }
    }

    /** The cluster is read-only until a write window opens; the dry run needs it too. */
    data object RequiresWriteWindow : DescriptorActionPreview

    /** The guard does not let the request proceed as it stands, or it was prepared on another cluster. */
    data class Rejected(val reason: String) : DescriptorActionPreview

    /** The server refused the dry run: permissions, an invalid object, a conflict. Nothing was changed. */
    data class Refused(val failure: KubeFailure) : DescriptorActionPreview

    /** The dry run did not finish. Nothing was changed. */
    data class NotFinished(val result: WriteResult?) : DescriptorActionPreview
}

/**
 * The dry run of a prepared action (0.5 design, section 5: "every descriptor action is dry-run through `PreviewWrite`"):
 * its plan through [PlanWrite], then a server-side dry run of exactly its request through [PreviewWrite], which logs it as
 * one and, for a create, gets the guard's receipt of it.
 */
@Inject
class PreviewDescriptorAction(private val preview: PreviewWrite, private val plan: PlanWrite, private val guard: ActionGuard) {
    suspend operator fun invoke(cluster: ClusterId, action: PreparedDescriptorAction): DescriptorActionPreview {
        if (action.cluster != cluster) return DescriptorActionPreview.Rejected(OTHER_CLUSTER)
        val request = action.request
        // Marked before the dry run: a lock while it runs makes the send prepare again.
        val mark = guard.previewMark()
        val ready = when (val planned = plan(cluster, request)) {
            is WritePlan.Ready -> planned
            is WritePlan.NeedsWriteWindow -> return DescriptorActionPreview.RequiresWriteWindow
            is WritePlan.Refused -> return DescriptorActionPreview.Rejected(planned.reason)
            is WritePlan.Failed -> return DescriptorActionPreview.Refused(planned.failure)
        }
        val dryRun = preview.dryRun(cluster, request, action.origin)
        val result = when (val progress = dryRun.progress) {
            is WriteProgress.Finished -> progress.result
            WriteProgress.RequiresWriteWindow -> return DescriptorActionPreview.RequiresWriteWindow
            is WriteProgress.Rejected -> return DescriptorActionPreview.Rejected(progress.reason)
            else -> return DescriptorActionPreview.NotFinished(null)
        }
        return when (result) {
            is WriteResult.Accepted -> {
                // A create is confirmed on its receipt; without one it could not be confirmed at all.
                if (request.verb == ActionVerb.CREATE && dryRun.receipt == null) return DescriptorActionPreview.NotFinished(result)
                DescriptorActionPreview.Ready.of(
                    action,
                    ready.cluster,
                    ready.tier,
                    ready.friction,
                    ready.cancelDelay,
                    dryRun.receipt,
                    result.answer?.warnings.orEmpty(),
                    mark,
                )
            }
            is WriteResult.Failed -> DescriptorActionPreview.Refused(result.failure)
            else -> DescriptorActionPreview.NotFinished(result)
        }
    }
}

/**
 * Sends a previewed action (0.5 design, section 5): exactly the request of [DescriptorActionPreview.Ready] through
 * [WriteGate], with the user's [Confirmation] from the sheet. Nothing is rendered again: `now` and `stamp` are what the
 * preview showed and the dry run sent. The guard decides again at the confirmation and at the send. A preview made before a
 * lock or a trip to the background, or longer ago than a receipt lasts, sends nothing: dry run again.
 */
@Inject
class RunDescriptorAction(private val gate: WriteGate, private val guard: ActionGuard) {
    /** [cancelFor] asks for more time to cancel than the guard gives, as at [WriteGate.invoke]; it never shortens it. */
    operator fun invoke(
        cluster: ClusterId,
        preview: DescriptorActionPreview.Ready,
        confirmation: Confirmation,
        cancelFor: Duration = Duration.ZERO,
    ): Flow<WriteProgress> {
        if (preview.action.cluster != cluster) return flowOf(WriteProgress.Rejected(OTHER_CLUSTER))
        if (!guard.previewHolds(preview.mark)) return flowOf(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN))
        return gate.sendFrom(cluster, preview.action.request, confirmation, preview.action.origin, cancelFor)
    }
}

/** Why an action prepared on another cluster is refused: its object, its version and its call are that cluster's. */
internal const val OTHER_CLUSTER = "The action was prepared for another cluster; prepare it again here"
