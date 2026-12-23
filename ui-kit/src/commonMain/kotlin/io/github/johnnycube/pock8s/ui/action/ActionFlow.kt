package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.MetadataEdit
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.InverseAction
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.guard.confirmationWithoutSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Where a standard action stands on screen: the step the user is in, and the notice of the last one. */
@Immutable
data class ActionFlowState(val step: ActionStep? = null, val notice: ActionNotice? = null)

/** One step of a standard action. Each names the object and the action, so the sheet's title never goes stale. */
@Immutable
sealed interface ActionStep {
    val ref: ObjectRef
    val action: StandardAction

    /** Reading the object, preparing the request or planning it. */
    data class Working(override val ref: ObjectRef, override val action: StandardAction) : ActionStep

    /** The count, as typed; [before] is the count read from the object, when it says one. */
    data class ScaleInput(override val ref: ObjectRef, val count: String, val before: Int?, val invalid: Boolean = false) : ActionStep {
        override val action: StandardAction get() = StandardAction.SCALE
    }

    /**
     * The lines of a label or annotation edit. [current] is what the object has now, without what the app masks, shown
     * so the user sees what they change. [problem] is the first line that is not a change.
     */
    data class MetadataInput(
        override val ref: ObjectRef,
        override val action: StandardAction,
        val text: String,
        val current: Map<String, String>,
        val problem: MetadataEdit.Refused? = null,
    ) : ActionStep

    /** The deployment's revisions, newest first; [chosen] is the one to go back to. The current one is not offered. */
    data class UndoInput(override val ref: ObjectRef, val revisions: List<RolloutRevision>, val chosen: Long?) : ActionStep {
        override val action: StandardAction get() = StandardAction.UNDO_ROLLOUT
    }

    data class DeleteInput(override val ref: ObjectRef, val propagation: Propagation = Propagation.BACKGROUND) : ActionStep {
        override val action: StandardAction get() = StandardAction.DELETE
    }

    /**
     * The confirmation the guard asks for. [dryRun] is the server's answer to the same request as a dry run, which a T3
     * action gets before its name can be typed: the field opens once the server accepted it.
     */
    data class Confirm(
        override val ref: ObjectRef,
        override val action: StandardAction,
        val target: WriteTarget,
        val facts: ActionFacts,
        val friction: Friction,
        val dryRun: DryRun? = null,
    ) : ActionStep

    /** The cluster is read-only right now; a fresh authentication opens its write window. */
    data class ReadOnly(override val ref: ObjectRef, override val action: StandardAction, val target: WriteTarget) : ActionStep

    /** Confirmed and waiting its cancel delay (every delete waits five seconds); Cancel still stops it. */
    data class Counting(
        override val ref: ObjectRef,
        override val action: StandardAction,
        val target: WriteTarget,
        val facts: ActionFacts,
        val remaining: Duration,
        val total: Duration,
    ) : ActionStep
}

/**
 * The server's answer to the dry run of a T3 action. Only [Accepted] opens the name field, and [ActionFlow] takes no
 * typed confirmation before it (M4-2 review L7).
 */
@Immutable
sealed interface DryRun {
    data object Running : DryRun

    data object Accepted : DryRun

    /** The server or the guard said no: [failure] says why, null when the guard stopped it. Sending would fail too. */
    data class Refused(val failure: KubeFailure?) : DryRun

    /** No answer came back (a timeout, a lost connection): it says nothing about the request, so it may be asked again. */
    data object Unanswered : DryRun
}

/** How the last action ended, shown below the screen until it is dismissed (a success goes by itself). */
@Immutable
sealed interface ActionNotice {
    val ref: ObjectRef
    val action: StandardAction

    /** Applied. [pending] when the server still waits for finalizers; [undo] is offered for a T1 action off production. */
    data class Done(
        override val ref: ObjectRef,
        override val action: StandardAction,
        val facts: ActionFacts,
        val pending: Boolean,
        val undo: InverseAction?,
    ) : ActionNotice

    /** The cluster refused it, or it never went out; nothing was applied. */
    data class Failed(override val ref: ObjectRef, override val action: StandardAction, val failure: KubeFailure) : ActionNotice

    /**
     * The answer never came back: it may have been applied. No retry, only Check. [job] is the Job a run now may have
     * created, named so the user looks for it rather than runs it again; Check then opens it (M4-2 review L8).
     */
    data class Unknown(
        override val ref: ObjectRef,
        override val action: StandardAction,
        val target: WriteTarget,
        val job: ObjectRef? = null,
    ) : ActionNotice

    /** Not sent: the guard, the confirmation or the object said no before the request. */
    data class NotSent(override val ref: ObjectRef, override val action: StandardAction, val reason: NotSentReason) : ActionNotice
}

enum class NotSentReason {
    /** The object is not there any more. */
    GONE,

    /** It already is as the action would make it. */
    ALREADY_DONE,

    /** A paused deployment is not rolled back; resume it first. */
    PAUSED,

    /** The revision is gone or is the one running. */
    NO_SUCH_REVISION,

    /** The guard refused the request or the confirmation, or the window closed in between. */
    REFUSED,

    /** The cluster is read-only and the write window did not open. */
    WINDOW_NOT_OPENED,

    /**
     * The write channel found the session's server or trust other than the ones the user confirmed (M4-5, A2 review L6):
     * the cluster's endpoint changed since, or the session is wired to another server. Nothing was sent.
     */
    SERVER_CHANGED,

    /**
     * The confirmation lapsed after the write channel took it and before the request went out: the app locked or went to
     * the background, the write window closed, or it ran out ([WriteResult.Lapsed]). Nothing was sent.
     */
    LAPSED,

    /** [LAPSED] before a later attempt, after the check had let an earlier one go ([WriteResult.LapsedAfterAttempt]). */
    LAPSED_AFTER_ATTEMPT,
}

sealed interface ActionEvent {
    data class CountChanged(val text: String) : ActionEvent

    data class LinesChanged(val text: String) : ActionEvent

    data class RevisionChosen(val revision: Long) : ActionEvent

    data class PropagationChosen(val propagation: Propagation) : ActionEvent

    /** The input is complete: prepare and plan. */
    data object Next : ActionEvent

    /** The confirmation the sheet made (`WriteConfirmation`). A typed one counts only after the dry run was accepted. */
    data class Confirmed(val confirmation: Confirmation) : ActionEvent

    /** Asks the server again after a dry run that got no answer. */
    data object RetryDryRun : ActionEvent

    /** Closes the step; during the cancel delay this cancels the write. */
    data object Cancel : ActionEvent

    data object OpenWindow : ActionEvent

    /** The inverse action of a [ActionNotice.Done]; a new action that passes the gate like any other. */
    data object Undo : ActionEvent

    /** Shows the object as the cluster has it now, after an unknown outcome; after a run now, the Job it may have made. */
    data object Check : ActionEvent

    data object DismissNotice : ActionEvent
}

/**
 * The standard actions of one cluster on screen (spec, "The standard actions"): the input, the confirmation the guard
 * asks for, the cancel delay and the outcome, the same for the list's sheet and the detail. The list and the detail
 * ViewModel each hold one in their scope.
 *
 * It never decides what is allowed: [PrepareAction] builds the request from the object as the cluster has it now,
 * `PlanWrite` says which confirmation it needs, and `WriteGate` decides again when the confirmation comes back. A T1
 * action off production runs at once with the confirmation `WriteConfirmation` gives for that friction; every other
 * confirmation comes from the sheet. An unknown outcome is never repeated by itself.
 *
 * A request that went out ([WriteProgress.Sending]) is no longer the screen's to stop: starting another action or
 * Cancel leaves it running, and its outcome waits behind the notice on screen (M4-2 review L10).
 */
class ActionFlow(
    private val cluster: ClusterId,
    private val steps: ActionSteps,
    private val scope: CoroutineScope,
    private val time: TimeSource = TimeSource.Monotonic,
    private val onCheck: (ObjectRef) -> Unit = {},
) {
    private val mutable = MutableStateFlow(ActionFlowState())
    val state: StateFlow<ActionFlowState> = mutable.asStateFlow()

    /** The prepared request and its plan, while the confirmation is on screen. */
    private var pending: Pending? = null

    /** The prepared request of the action on screen, planned again once a write window opened. */
    private var prepared: ActionPreparation.Ready? = null
    private var job: Job? = null

    /** Outcomes that came while another notice was on screen, oldest first; each shows when the one before goes. */
    private val queued = ArrayDeque<ActionNotice>()

    private class Pending(val ref: ObjectRef, val action: StandardAction, val ready: ActionPreparation.Ready, val plan: WritePlan.Ready)

    /** Starts [action] on [ref]; one that was still on screen is closed, and nothing it had not sent goes out. */
    fun start(ref: ObjectRef, action: StandardAction) = run { begin(ref, action) }

    fun onEvent(event: ActionEvent) {
        val step = mutable.value.step
        when (event) {
            is ActionEvent.CountChanged -> (step as? ActionStep.ScaleInput)?.let { setStep(it.copy(count = event.text, invalid = false)) }
            is ActionEvent.LinesChanged -> (step as? ActionStep.MetadataInput)?.let { setStep(it.copy(text = event.text, problem = null)) }
            is ActionEvent.RevisionChosen -> (step as? ActionStep.UndoInput)?.let { setStep(it.copy(chosen = event.revision)) }
            is ActionEvent.PropagationChosen -> (step as? ActionStep.DeleteInput)?.let { setStep(it.copy(propagation = event.propagation)) }
            ActionEvent.Next -> next(step)
            is ActionEvent.Confirmed -> pending?.takeIf { step is ActionStep.Confirm && step.accepts() }
                ?.let { run { send(it, event.confirmation) } }
            ActionEvent.RetryDryRun -> (step as? ActionStep.Confirm)?.takeIf { it.dryRun == DryRun.Unanswered }?.let { confirm ->
                val ready = pending?.ready ?: return@let
                run {
                    setStep(confirm.copy(dryRun = DryRun.Running))
                    setStep(confirm.copy(dryRun = dryRun(ready.request)))
                }
            }
            ActionEvent.Cancel -> {
                job?.cancel()
                pending = null
                prepared = null
                setStep(null)
            }
            ActionEvent.OpenWindow -> (step as? ActionStep.ReadOnly)?.let { readOnly -> run { openWindow(readOnly) } }
            ActionEvent.Undo -> (mutable.value.notice as? ActionNotice.Done)?.let { done ->
                val inverse = done.undo ?: return@let
                run { prepareAndPlan(done.ref, inverse.action, inverse.input) }
            }
            ActionEvent.Check -> mutable.value.notice?.let { notice ->
                showNext()
                onCheck((notice as? ActionNotice.Unknown)?.job ?: notice.ref)
            }
            ActionEvent.DismissNotice -> showNext()
        }
    }

    /** A typed confirmation is taken only once the server accepted the dry run of the same request. */
    private fun ActionStep.Confirm.accepts(): Boolean = friction !is Friction.TypedConfirmation || dryRun == DryRun.Accepted

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    private fun next(step: ActionStep?) {
        when (step) {
            is ActionStep.ScaleInput -> {
                val count = step.count.trim().toIntOrNull()?.takeIf { it in 0..PrepareAction.MAX_REPLICAS }
                if (count == null) {
                    setStep(step.copy(invalid = true))
                } else {
                    run { prepareAndPlan(step.ref, step.action, ActionInput.Replicas(count)) }
                }
            }
            is ActionStep.MetadataInput -> run { prepareAndPlan(step.ref, step.action, ActionInput.MetadataLines(step.text), step) }
            is ActionStep.UndoInput -> step.chosen?.let { revision ->
                run { prepareAndPlan(step.ref, step.action, ActionInput.Revision(revision)) }
            }
            is ActionStep.DeleteInput -> run { prepareAndPlan(step.ref, step.action, ActionInput.DeleteWith(step.propagation)) }
            else -> Unit
        }
    }

    private suspend fun begin(ref: ObjectRef, action: StandardAction) {
        pending = null
        prepared = null
        // A success's notice makes room; a failure or an unknown outcome stays until the user dismissed it.
        if (mutable.value.notice is ActionNotice.Done) showNext()
        setStep(ActionStep.Working(ref, action))
        when (action) {
            StandardAction.SCALE -> read(ref, action) { detail ->
                val before = (detail.content.at("spec", "replicas") as? FieldNode.Numeric)?.literal?.toIntOrNull()
                setStep(ActionStep.ScaleInput(ref, before?.toString().orEmpty(), before))
            }
            StandardAction.EDIT_LABELS, StandardAction.EDIT_ANNOTATIONS -> read(ref, action) { detail ->
                val current = if (action == StandardAction.EDIT_LABELS) detail.labels else detail.annotations - SecretMasking.LAST_APPLIED
                setStep(ActionStep.MetadataInput(ref, action, text = "", current = current))
            }
            StandardAction.UNDO_ROLLOUT -> when (val history = steps.history(cluster, ref)) {
                is Outcome.Failure -> notice(ActionNotice.Failed(ref, action, history.failure))
                is Outcome.Success -> {
                    val chosen = history.value.firstOrNull { !it.current }?.revision
                    if (chosen == null) {
                        notice(ActionNotice.NotSent(ref, action, NotSentReason.NO_SUCH_REVISION))
                    } else {
                        setStep(ActionStep.UndoInput(ref, history.value, chosen))
                    }
                }
            }
            StandardAction.DELETE -> setStep(ActionStep.DeleteInput(ref))
            else -> prepareAndPlan(ref, action, ActionInput.None)
        }
    }

    private suspend fun read(ref: ObjectRef, action: StandardAction, then: (ObjectDetail) -> Unit) {
        when (val state = steps.read(cluster, ref)) {
            is ObjectState.Ready -> then(state.detail)
            is ObjectState.Deleted -> notice(ActionNotice.NotSent(ref, action, NotSentReason.GONE))
            is ObjectState.Forbidden -> notice(ActionNotice.Failed(ref, action, state.failure))
            is ObjectState.Unreachable -> notice(ActionNotice.Failed(ref, action, state.cause))
            is ObjectState.Failed -> notice(ActionNotice.Failed(ref, action, state.failure))
            ObjectState.Loading -> notice(ActionNotice.Failed(ref, action, KubeFailure.Timeout))
        }
    }

    private suspend fun prepareAndPlan(ref: ObjectRef, action: StandardAction, input: ActionInput, edit: ActionStep.MetadataInput? = null) {
        val before = mutable.value.step
        setStep(ActionStep.Working(ref, action))
        when (val prepared = steps.prepare(cluster, ref, action, input)) {
            is ActionPreparation.Ready -> plan(ref, action, prepared)
            is ActionPreparation.InvalidEdit -> setStep((edit ?: before as? ActionStep.MetadataInput)?.copy(problem = prepared.edit))
            is ActionPreparation.Failed -> notice(ActionNotice.Failed(ref, action, prepared.failure))
            is ActionPreparation.Refused -> when (prepared.reason) {
                ActionPreparation.Reason.INVALID_INPUT -> setStep((before as? ActionStep.ScaleInput)?.copy(invalid = true))
                else -> notice(ActionNotice.NotSent(ref, action, reasonOf(prepared.reason)))
            }
        }
    }

    private suspend fun plan(ref: ObjectRef, action: StandardAction, ready: ActionPreparation.Ready) {
        prepared = ready
        when (val plan = steps.plan(cluster, ready.request)) {
            is WritePlan.Ready -> {
                val pending = Pending(ref, action, ready, plan).also { pending = it }
                val confirm = ActionStep.Confirm(ref, action, WriteTarget.of(plan.cluster, ready.request), ready.facts, plan.friction)
                val implicit = confirmationWithoutSheet(plan.friction)
                when {
                    implicit != null -> send(pending, implicit)
                    plan.friction is Friction.TypedConfirmation -> {
                        setStep(confirm.copy(dryRun = DryRun.Running))
                        setStep(confirm.copy(dryRun = dryRun(ready.request)))
                    }
                    else -> setStep(confirm)
                }
            }
            is WritePlan.NeedsWriteWindow -> setStep(ActionStep.ReadOnly(ref, action, WriteTarget.of(plan.cluster, ready.request)))
            is WritePlan.Refused -> notice(ActionNotice.NotSent(ref, action, NotSentReason.REFUSED))
            is WritePlan.Failed -> notice(ActionNotice.Failed(ref, action, plan.failure))
        }
    }

    private suspend fun dryRun(request: ActionRequest): DryRun = when (val answer = steps.preview(cluster, request)) {
        is WriteProgress.Finished -> when (val result = answer.result) {
            is WriteResult.Accepted -> DryRun.Accepted
            is WriteResult.Failed -> if (result.failure.unanswered()) DryRun.Unanswered else DryRun.Refused(result.failure)
            is WriteResult.Unknown -> DryRun.Unanswered
            WriteResult.TicketRefused, WriteResult.Lapsed, WriteResult.LapsedAfterAttempt, WriteResult.ServerChanged,
            is WriteResult.Unsupported,
            -> DryRun.Refused(null)
        }
        else -> DryRun.Refused(null)
    }

    private fun KubeFailure.unanswered(): Boolean = this == KubeFailure.Timeout || this is KubeFailure.Unreachable

    private suspend fun openWindow(step: ActionStep.ReadOnly) {
        when (steps.openWindow(cluster)) {
            WindowAnswer.OPENED -> {
                // Planned again: the window changes the friction (held sheet, no Undo) and the plan says so.
                val ready = prepared ?: return
                setStep(ActionStep.Working(step.ref, step.action))
                plan(step.ref, step.action, ready)
            }
            WindowAnswer.CANCELLED -> Unit
            WindowAnswer.NOT_OPENED ->
                notice(ActionNotice.NotSent(step.ref, step.action, NotSentReason.WINDOW_NOT_OPENED))
        }
    }

    private suspend fun send(pending: Pending, confirmation: Confirmation) {
        val ref = pending.ref
        val action = pending.action
        val target = WriteTarget.of(pending.plan.cluster, pending.ready.request)
        val undo = pending.ready.inverse.takeIf { pending.plan.friction == Friction.UndoSnackbar }
        var ticker: Job? = null
        val sending = currentCoroutineContext()[Job]
        try {
            steps.send(cluster, pending.ready.request, confirmation).collect { progress ->
                when (progress) {
                    is WriteProgress.Confirmed -> if (progress.sendsIn > Duration.ZERO) {
                        val mark = time.markNow()
                        ticker = scope.launch {
                            while (true) {
                                val left = (progress.sendsIn - mark.elapsedNow()).coerceAtLeast(Duration.ZERO)
                                setStep(ActionStep.Counting(ref, action, target, pending.ready.facts, left, progress.sendsIn))
                                if (left == Duration.ZERO) break
                                delay(TICK)
                            }
                        }
                    } else {
                        setStep(null)
                    }
                    WriteProgress.Sending -> {
                        ticker?.cancel()
                        setStep(null)
                        // Out of the screen's hands: a later start or Cancel no longer cancels this collector.
                        if (job === sending) job = null
                    }
                    is WriteProgress.Finished -> {
                        val outcome = outcome(ref, action, pending.ready.facts, target, progress.result, undo)
                        if (this.pending === pending) notice(outcome) else post(outcome)
                    }
                    WriteProgress.RequiresWriteWindow -> setStep(ActionStep.ReadOnly(ref, action, target))
                    is WriteProgress.Rejected, is WriteProgress.Refused -> notice(ActionNotice.NotSent(ref, action, NotSentReason.REFUSED))
                }
            }
        } finally {
            ticker?.cancel()
        }
    }

    private fun outcome(
        ref: ObjectRef,
        action: StandardAction,
        facts: ActionFacts,
        target: WriteTarget,
        result: WriteResult,
        undo: InverseAction?,
    ): ActionNotice = when (result) {
        is WriteResult.Accepted -> ActionNotice.Done(ref, action, facts, result.pending, undo)
        is WriteResult.Failed -> ActionNotice.Failed(ref, action, result.failure)
        is WriteResult.Unknown -> ActionNotice.Unknown(
            ref,
            action,
            target,
            facts.jobName?.let {
                ObjectRef(GroupKind.JOB, ref.namespace, it)
            },
        )
        WriteResult.TicketRefused, is WriteResult.Unsupported -> ActionNotice.NotSent(ref, action, NotSentReason.REFUSED)
        WriteResult.ServerChanged -> ActionNotice.NotSent(ref, action, NotSentReason.SERVER_CHANGED)
        WriteResult.Lapsed -> ActionNotice.NotSent(ref, action, NotSentReason.LAPSED)
        WriteResult.LapsedAfterAttempt -> ActionNotice.NotSent(ref, action, NotSentReason.LAPSED_AFTER_ATTEMPT)
    }

    private fun reasonOf(reason: ActionPreparation.Reason): NotSentReason = when (reason) {
        ActionPreparation.Reason.GONE -> NotSentReason.GONE
        ActionPreparation.Reason.ALREADY_DONE -> NotSentReason.ALREADY_DONE
        ActionPreparation.Reason.PAUSED -> NotSentReason.PAUSED
        ActionPreparation.Reason.NO_SUCH_REVISION -> NotSentReason.NO_SUCH_REVISION
        ActionPreparation.Reason.INVALID_INPUT, ActionPreparation.Reason.NOT_OFFERED -> NotSentReason.REFUSED
    }

    private fun setStep(step: ActionStep?) = mutable.update { it.copy(step = step) }

    /** The outcome of the action on screen: its step closes. */
    private fun notice(notice: ActionNotice) {
        pending = null
        prepared = null
        setStep(null)
        post(notice)
    }

    /** Shows [notice], or queues it behind the one on screen; the step on screen stays. */
    private fun post(notice: ActionNotice) {
        if (mutable.value.notice == null) mutable.update { it.copy(notice = notice) } else queued.addLast(notice)
    }

    private fun showNext() = mutable.update { it.copy(notice = queued.removeFirstOrNull()) }

    private companion object {
        val TICK = 100.milliseconds
    }
}
