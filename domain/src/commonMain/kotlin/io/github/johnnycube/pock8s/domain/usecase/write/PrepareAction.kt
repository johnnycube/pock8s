package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.MetadataEdit
import io.github.johnnycube.pock8s.domain.action.OfferedActions
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.StandardActions
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What a confirmation says about an action besides the object: the facts read from the cluster and the input. */
data class ActionFacts(
    val action: StandardAction,
    /** The count a scale starts from, when the object says it (a custom kind's scale may not). */
    val replicasBefore: Int? = null,
    val replicasAfter: Int? = null,
    val revision: RolloutRevision? = null,
    val jobName: String? = null,
    val propagation: Propagation? = null,
    val metadata: MetadataEdit.Parsed? = null,
    /** A pod that a ReplicaSet, a StatefulSet or a DaemonSet controls, and so gets back: only then does a screen say so. */
    val replacedByController: Boolean = false,
    val hasFinalizers: Boolean = false,
)

/** The action that takes a T1 action back, for the undo snackbar. */
data class InverseAction(val action: StandardAction, val input: ActionInput)

sealed interface ActionPreparation {
    /** Plan [request] with `PlanWrite`, then confirm it. [inverse] is offered as Undo where the friction allows one. */
    data class Ready(val request: ActionRequest, val facts: ActionFacts, val inverse: InverseAction?) : ActionPreparation

    data class Refused(val reason: Reason) : ActionPreparation

    /** A metadata edit with a line that is not a change. */
    data class InvalidEdit(val edit: MetadataEdit.Refused) : ActionPreparation

    data class Failed(val failure: KubeFailure) : ActionPreparation

    enum class Reason {
        /** The object is not there any more. */
        GONE,

        /** It is already so: cordoned, suspended, paused, or not. The screen read it before the change. */
        ALREADY_DONE,

        /** `kubectl rollout undo` and `kubectl rollout restart` refuse a paused Deployment: resume it first. */
        PAUSED,

        /** No revision with that number, or one the Deployment runs now. */
        NO_SUCH_REVISION,

        /** A count outside 0 to [PrepareAction.MAX_REPLICAS]. */
        INVALID_INPUT,

        /** The action does not act on this kind, or lacks the input it needs. */
        NOT_OFFERED,
    }
}

/**
 * The first step of a standard action (spec, "The standard actions"): reads the object as the cluster holds it now and
 * builds the one request the action sends. A delete carries the object's owners, finalizers and uid, so its tier and its
 * precondition come from the live object and not from what a screen remembers; a toggle that is already in the wanted
 * state is refused; an undo names a revision of the Deployment's history.
 *
 * Nothing is sent here. The request goes to `PlanWrite`, the confirmation and `WriteGate`, which decide again.
 */
@Inject
class PrepareAction(
    private val sessions: ClusterSessions,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    suspend operator fun invoke(cluster: ClusterId, ref: ObjectRef, action: StandardAction, input: ActionInput): ActionPreparation {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return ActionPreparation.Failed(opened.failure)
        }
        val state = withTimeoutOrNull(READ_WAIT) { session.resources.observe(ref).first { it !is ObjectState.Loading } }
            ?: return ActionPreparation.Failed(KubeFailure.Timeout)
        val detail = when (state) {
            is ObjectState.Ready -> state.detail
            is ObjectState.Deleted -> return ActionPreparation.Refused(ActionPreparation.Reason.GONE)
            is ObjectState.Forbidden -> return ActionPreparation.Failed(state.failure)
            is ObjectState.Unreachable -> return ActionPreparation.Failed(state.cause)
            is ObjectState.Failed -> return ActionPreparation.Failed(state.failure)
            ObjectState.Loading -> return ActionPreparation.Failed(KubeFailure.Timeout)
        }
        return prepare(session, ref, detail, action, input)
    }

    private suspend fun prepare(
        session: ClusterSession,
        ref: ObjectRef,
        detail: ObjectDetail,
        action: StandardAction,
        input: ActionInput,
    ): ActionPreparation {
        val facts = ActionFacts(action)
        fun reviewed(change: StandardChange, inverse: InverseAction? = null): ActionPreparation {
            val request = ActionRequest.standard(action.verb, ref.kind, ref.namespace, ref.name, change)
            if (StandardActions.violation(request) != null) return ActionPreparation.Refused(ActionPreparation.Reason.NOT_OFFERED)
            return ActionPreparation.Ready(request, facts, inverse)
        }
        fun toggle(path: List<String>, on: Boolean, change: StandardChange, inverse: StandardAction): ActionPreparation =
            if (OfferedActions.isOn(detail, path) == on) {
                ActionPreparation.Refused(ActionPreparation.Reason.ALREADY_DONE)
            } else {
                reviewed(change, InverseAction(inverse, ActionInput.None))
            }
        return when (action) {
            StandardAction.SCALE -> scale(ref, detail, input as? ActionInput.Replicas ?: return notOffered())
            StandardAction.RESTART ->
                // As kubectl: a paused rollout would not restart anything until resumed, and then do it unasked.
                if (ref.kind == GroupKind.DEPLOYMENT && OfferedActions.isOn(detail, OfferedActions.PAUSED)) {
                    ActionPreparation.Refused(ActionPreparation.Reason.PAUSED)
                } else {
                    reviewed(StandardChange.Restart(rfc3339(clock.now())))
                }
            StandardAction.PAUSE_ROLLOUT ->
                toggle(OfferedActions.PAUSED, on = true, StandardChange.Paused(true), StandardAction.RESUME_ROLLOUT)
            StandardAction.RESUME_ROLLOUT ->
                toggle(OfferedActions.PAUSED, on = false, StandardChange.Paused(false), StandardAction.PAUSE_ROLLOUT)
            StandardAction.CORDON ->
                toggle(OfferedActions.UNSCHEDULABLE, on = true, StandardChange.Unschedulable(true), StandardAction.UNCORDON)
            StandardAction.UNCORDON ->
                toggle(OfferedActions.UNSCHEDULABLE, on = false, StandardChange.Unschedulable(false), StandardAction.CORDON)
            StandardAction.SUSPEND -> toggle(OfferedActions.SUSPEND, on = true, StandardChange.Suspended(true), StandardAction.RESUME)
            StandardAction.RESUME -> toggle(OfferedActions.SUSPEND, on = false, StandardChange.Suspended(false), StandardAction.SUSPEND)
            StandardAction.UNDO_ROLLOUT -> {
                val wanted = (input as? ActionInput.Revision)?.revision ?: return notOffered()
                if (ref.kind != GroupKind.DEPLOYMENT) return notOffered()
                if (OfferedActions.isOn(detail, OfferedActions.PAUSED)) return ActionPreparation.Refused(ActionPreparation.Reason.PAUSED)
                val history = when (val read = session.resources.rolloutHistory(ref)) {
                    is Outcome.Success -> read.value
                    is Outcome.Failure -> return ActionPreparation.Failed(read.failure)
                }
                val revision = history.firstOrNull { it.revision == wanted && !it.current }
                    ?: return ActionPreparation.Refused(ActionPreparation.Reason.NO_SUCH_REVISION)
                val ready = reviewed(StandardChange.UndoTo(revision.revision, revision.replicaSet, detail.uid))
                if (ready is ActionPreparation.Ready) ready.copy(facts = facts.copy(revision = revision)) else ready
            }
            StandardAction.RUN_NOW -> {
                val job = jobName(ref.name)
                val ready = reviewed(StandardChange.RunJob(job, detail.uid))
                if (ready is ActionPreparation.Ready) ready.copy(facts = facts.copy(jobName = job)) else ready
            }
            StandardAction.EDIT_LABELS, StandardAction.EDIT_ANNOTATIONS -> {
                val lines = input as? ActionInput.MetadataLines ?: return notOffered()
                val field = if (action == StandardAction.EDIT_LABELS) MetadataField.LABELS else MetadataField.ANNOTATIONS
                when (val edit = MetadataEdit.parse(lines.text, field)) {
                    is MetadataEdit.Refused -> ActionPreparation.InvalidEdit(edit)
                    is MetadataEdit.Parsed -> {
                        val ready = reviewed(StandardChange.Metadata(field, edit.set, edit.remove))
                        if (ready is ActionPreparation.Ready) ready.copy(facts = facts.copy(metadata = edit)) else ready
                    }
                }
            }
            StandardAction.DELETE -> {
                val propagation = (input as? ActionInput.DeleteWith)?.propagation ?: return notOffered()
                // The kind of the controller, not only that there is one: a pod of a KubeVirt VM or a Spark driver has a
                // controller too, and does not come back as it was (M4-2 review M1).
                val controller = detail.owners.firstOrNull { it.controller }?.ref?.kind
                val finalizers = detail.finalizers.isNotEmpty()
                val change = StandardChange.Delete.read(ref, propagation, detail.uid, controller, finalizers)
                val request = ActionRequest.standard(StandardAction.DELETE.verb, ref.kind, ref.namespace, ref.name, change)
                if (StandardActions.violation(request) != null) return notOffered()
                val replaced = ref.kind == GroupKind.POD && controller in RiskClassifier.podReplacingControllers
                ActionPreparation.Ready(
                    request,
                    facts.copy(propagation = propagation, replacedByController = replaced, hasFinalizers = finalizers),
                    inverse = null,
                )
            }
        }
    }

    private fun scale(ref: ObjectRef, detail: ObjectDetail, input: ActionInput.Replicas): ActionPreparation {
        val count = input.count
        if (count !in 0..MAX_REPLICAS) return ActionPreparation.Refused(ActionPreparation.Reason.INVALID_INPUT)
        // A custom kind's scale may map anywhere in its spec; only `spec.replicas` is known to be the count.
        val before = (detail.content.at("spec", "replicas") as? FieldNode.Numeric)?.literal?.toIntOrNull()
        val request = ActionRequest(
            StandardAction.SCALE.verb,
            ref.kind,
            ref.namespace,
            listOf(ref.name),
            subresource = SCALE_SUBRESOURCE,
            patchType = PatchType.MERGE,
            body = """{"spec":{"replicas":$count}}""",
            replicas = count,
        )
        val inverse = before?.takeIf { it != count }?.let { InverseAction(StandardAction.SCALE, ActionInput.Replicas(it)) }
        return ActionPreparation.Ready(request, ActionFacts(StandardAction.SCALE, before, count), inverse)
    }

    /** `<cronjob>-manual-<five characters>`, at most 63 characters, as dashboards name a manual run. */
    private fun jobName(cronJob: String): String {
        val suffix = ids.newId().lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.takeLast(SUFFIX).padStart(SUFFIX, '0')
        val stem = cronJob.take(StandardActions.MAX_JOB_NAME - MANUAL.length - SUFFIX).trimEnd('-', '.')
        return "$stem$MANUAL$suffix"
    }

    private fun notOffered() = ActionPreparation.Refused(ActionPreparation.Reason.NOT_OFFERED)

    companion object {
        /** A count no workload of a phone-sized admin task needs; a typo of an extra zero or two stops here. */
        const val MAX_REPLICAS: Int = 10_000

        /** How long the object may take to arrive, through the session's watch of it. */
        val READ_WAIT: Duration = 10.seconds

        private const val SCALE_SUBRESOURCE = "scale"
        private const val MANUAL = "-manual-"
        private const val SUFFIX = 5

        /** RFC 3339 in whole seconds and UTC, as kubectl's `restartedAt`. */
        fun rfc3339(at: Instant): String = Instant.fromEpochSeconds(at.epochSeconds).toString()
    }
}
