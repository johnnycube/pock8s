package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.MetadataEdit
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.InverseAction
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.github.johnnycube.pock8s.ui.guard.SECOND_TAP
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.guard.confirmationWithoutSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Where the standard actions of a screen stand: the step the user is in, the notice of the last one, the writes that went
 * out and have no answer yet, and the stored profile of the cluster, which every notice names (null until it was read).
 */
@Immutable
data class ActionFlowState(
    val step: ActionStep? = null,
    val notice: ActionNotice? = null,
    val sending: List<SendingAction> = emptyList(),
    val cluster: ClusterProfile? = null,
    /** The last change of the step's text field that [step] knows of (`rememberFieldText`). */
    val typed: Int = 0,
)

/** A confirmed standard action without an answer yet; not [sent] while the cluster's session is still being opened. */
@Immutable
data class SendingAction(val ref: ObjectRef, val action: StandardAction, val sent: Boolean)

/** One step of a standard action. Each names the object and the action, so the sheet's title never goes stale. */
@Immutable
sealed interface ActionStep {
    val ref: ObjectRef
    val action: StandardAction

    /** Reading the object, preparing the request or planning it. */
    data class Working(override val ref: ObjectRef, override val action: StandardAction) : ActionStep

    /**
     * The same action on the same object is under way: [sent] and without an answer, or not sent yet, as while it counts
     * down. Started again, it may run twice. The user decides ([ActionEvent.Next] goes on), and what goes on passes the
     * gate like any other. [input] is what an Undo brings along; null when the action asks for its input itself.
     */
    data class StillOut(
        override val ref: ObjectRef,
        override val action: StandardAction,
        val sent: Boolean,
        val input: ActionInput? = null,
    ) : ActionStep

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

    /** The server said no: [failure] says why. Sending would fail too. */
    data class Refused(val failure: KubeFailure) : DryRun

    /** It ended before the server judged the request, for example without a login; it may be asked again. */
    data class Failed(val failure: KubeFailure) : DryRun

    /** It never went out, so the server said nothing (review M10): [reason] says why, and a lapsed one may be asked again. */
    data class NotSent(val reason: NotSentReason) : DryRun

    /** No answer came back (a timeout, a lost connection): it says nothing about the request, so it may be asked again. */
    data object Unanswered : DryRun

    /** Whether asking once more can end differently. */
    val canAskAgain: Boolean
        get() = when (this) {
            Unanswered, is Failed -> true
            is NotSent -> reason == NotSentReason.LAPSED || reason == NotSentReason.LAPSED_AFTER_ATTEMPT
            Running, Accepted, is Refused -> false
        }
}

/** The dry run's answer in the words of the sheet: what the server said, and what it never saw, are not the same. */
internal fun dryRunOf(progress: WriteProgress): DryRun = when (progress) {
    is WriteProgress.Finished -> when (val result = progress.result) {
        is WriteResult.Accepted -> DryRun.Accepted
        is WriteResult.Failed -> dryRunOf(result.failure)
        is WriteResult.Unknown -> DryRun.Unanswered
        WriteResult.TicketRefused, WriteResult.Lapsed -> DryRun.NotSent(NotSentReason.LAPSED)
        WriteResult.LapsedAfterAttempt -> DryRun.NotSent(NotSentReason.LAPSED_AFTER_ATTEMPT)
        WriteResult.ServerChanged -> DryRun.NotSent(NotSentReason.SERVER_CHANGED)
        is WriteResult.Unsupported -> DryRun.NotSent(NotSentReason.REFUSED)
    }
    else -> DryRun.NotSent(NotSentReason.REFUSED)
}

internal fun dryRunOf(failure: KubeFailure): DryRun = when (failure) {
    KubeFailure.Timeout, is KubeFailure.Unreachable -> DryRun.Unanswered
    is KubeFailure.Server, is KubeFailure.Forbidden, is KubeFailure.AdmissionDenied, is KubeFailure.Conflict,
    is KubeFailure.NotFound, is KubeFailure.Invalid, is KubeFailure.NotAllowed,
    -> DryRun.Refused(failure)
    else -> DryRun.Failed(failure)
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

    /** The user started another action while this one still counted down. */
    REPLACED,

    /** [LAPSED] before a later attempt, after the check had let an earlier one go ([WriteResult.LapsedAfterAttempt]). */
    LAPSED_AFTER_ATTEMPT,
}

sealed interface ActionEvent {
    /** [edit] is the field's number of the change, here and in [LinesChanged]. */
    data class CountChanged(val text: String, val edit: Int = 0) : ActionEvent

    data class LinesChanged(val text: String, val edit: Int = 0) : ActionEvent

    data class RevisionChosen(val revision: Long) : ActionEvent

    data class PropagationChosen(val propagation: Propagation) : ActionEvent

    /** The input is complete: prepare and plan. */
    data object Next : ActionEvent

    /** The confirmation the sheet made (`WriteConfirmation`). A typed one counts only after the dry run was accepted. */
    data class Confirmed(
        val confirmation: Confirmation,
        /** More time to cancel than the guard gives, for a person who set longer times to act; zero asks for none. */
        val cancelFor: Duration = Duration.ZERO,
    ) : ActionEvent

    /** Asks the server again after a dry run that [DryRun.canAskAgain]. */
    data object RetryDryRun : ActionEvent

    /** Closes the step; during the cancel delay this cancels the write. */
    data object Cancel : ActionEvent

    data object OpenWindow : ActionEvent

    /**
     * The inverse action of [notice], the one it was tapped on; a new action that passes the gate like any other. Another
     * success may have taken its place meanwhile, and that one is not what the user undid.
     */
    data class Undo(val notice: ActionNotice.Done) : ActionEvent

    /** Shows the object as the cluster has it now, after an unknown outcome; after a run now, the Job it may have made. */
    data object Check : ActionEvent

    data object DismissNotice : ActionEvent

    /** The time of the notice of a success is over. No tap emptied the place, so a success that comes later takes its Undo at once. */
    data object NoticeExpired : ActionEvent

    /** The notice is on screen, so the user can know it: the shell does not say it again once the screen is gone. */
    data object NoticeShown : ActionEvent
}

/** What the replica count takes of [text], for its field and its flow: one digit more than the largest count has. */
internal fun cleanCount(text: String): String = text.filter(Char::isDigit).take(MAX_COUNT_DIGITS)

private const val MAX_COUNT_DIGITS = 6

/**
 * What a delete asks before its confirmation. A namespace, a kind of its own and a volume take what they hold with them
 * whatever the propagation, so offering "what it owns stays" there would promise something else (review M8).
 */
internal val ObjectRef.offersPropagation: Boolean get() = kind !in TAKES_ITS_CONTENT

internal val CUSTOM_RESOURCE_DEFINITION = GroupKind("apiextensions.k8s.io", "CustomResourceDefinition")
internal val PERSISTENT_VOLUME_CLAIM = GroupKind("", "PersistentVolumeClaim")
internal val PERSISTENT_VOLUME = GroupKind("", "PersistentVolume")
private val TAKES_ITS_CONTENT =
    setOf(GroupKind.NAMESPACE, CUSTOM_RESOURCE_DEFINITION, PERSISTENT_VOLUME_CLAIM, PERSISTENT_VOLUME)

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
 * What the user confirmed is the app's to finish, not the screen's ([ConfirmedWrites]): it goes on when the screen goes,
 * and while the screen is not on the display ([onScreen]) the shell shows how it goes and how it ended. A write that
 * counts down stops with Cancel, or when the user starts another action here, which a notice says. One that went out is
 * nobody's to stop: its outcome waits behind the notice on screen (M4-2 review L10). Each confirmation sends once: a
 * second tap finds nothing left to confirm.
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

    /** The prepared request and its plan, while the confirmation is on screen; taken by the first confirmation. */
    private var pending: Pending? = null

    /** The prepared request of the action on screen, planned again once a write window opened. */
    private var prepared: ActionPreparation.Ready? = null

    /** The step on screen's own work: reading, preparing, planning, the dry run. It ends with the screen. */
    private var job: Job? = null

    /**
     * The confirmed write that can still be cancelled: its step is the one on screen. No lock: the taps, the steps and the
     * write's own coroutine all run on the main thread, as [ConfirmedWrites] says.
     */
    private var cancellable: Write? = null

    /** When a notice came under a finger that may still tap: in place of another one, or after a tap took the last one away. */
    private var appearedAt: TimeMark? = null

    /** A tap took a notice away (Undo, Check, Dismiss) and none has appeared since, however long the place stays empty. */
    private var tappedAway = false
    private val notices = NoticeQueue<ActionNotice> { notice ->
        val before = mutable.value.notice
        if (notice != null && notice !== before) {
            // Straight after another one, whatever took that away: a finger may be on its way to the one that is gone.
            if (before != null || tappedAway) appearedAt = time.markNow()
            tappedAway = false
        }
        mutable.update { it.copy(notice = notice) }
    }

    /** The step on screen, or the work before it, is an Undo's: its notice is gone, so nothing may take its place unasked. */
    private var undoing = false

    /** The number [ConfirmedWrites] knows this flow by while its screen is not on the display; null while it is. */
    private var leftId: Int? = null

    /** The screen does not come back. */
    private var gone = false

    private class Pending(val ref: ObjectRef, val action: StandardAction, val ready: ActionPreparation.Ready, val plan: WritePlan.Ready)

    private class Write(val pending: Pending) {
        var job: Job? = null

        /** Shown as on its way; null while it counts down or once it ended. */
        var sending: SendingAction? = null
        val sent: Boolean get() = sending?.sent == true
    }

    init {
        scope.whenScreenGoes(::screenGone)
    }

    /** Starts [action] on [ref]; one that was still on screen is closed, and nothing it had not sent goes out. */
    fun start(ref: ObjectRef, action: StandardAction) {
        replaceCountdown()
        undoing = false
        run { begin(ref, action) }
    }

    fun onEvent(event: ActionEvent) {
        val step = mutable.value.step
        when (event) {
            is ActionEvent.CountChanged -> typed(event.edit) { now ->
                (now as? ActionStep.ScaleInput)?.copy(count = cleanCount(event.text), invalid = false)
            }
            is ActionEvent.LinesChanged -> typed(event.edit) { now ->
                (now as? ActionStep.MetadataInput)?.copy(text = event.text, problem = null)
            }
            is ActionEvent.RevisionChosen -> (step as? ActionStep.UndoInput)?.let { setStep(it.copy(chosen = event.revision)) }
            is ActionEvent.PropagationChosen -> (step as? ActionStep.DeleteInput)?.let { setStep(it.copy(propagation = event.propagation)) }
            ActionEvent.Next -> next(step)
            is ActionEvent.Confirmed -> pending?.takeIf { step is ActionStep.Confirm && step.accepts() }
                ?.let { send(it, event.confirmation, event.cancelFor) }
            ActionEvent.RetryDryRun -> (step as? ActionStep.Confirm)?.takeIf { it.dryRun?.canAskAgain == true }?.let { confirm ->
                val ready = pending?.ready ?: return@let
                run { dryRun(confirm, ready.request) }
            }
            ActionEvent.Cancel -> {
                job?.cancel()
                cancellable?.job?.cancel()
                cancellable = null
                pending = null
                prepared = null
                setStep(null)
            }
            ActionEvent.OpenWindow -> (step as? ActionStep.ReadOnly)?.let { readOnly -> run { openWindow(readOnly) } }
            is ActionEvent.Undo -> event.notice.takeIf { it == mutable.value.notice && takesUndo() }?.let { done ->
                val inverse = done.undo ?: return@let
                // Offered once: a second tap must not send the inverse a second time.
                takeAway()
                replaceCountdown()
                undoing = true
                run {
                    pending = null
                    prepared = null
                    if (!warned(done.ref, inverse.action, inverse.input)) prepareAndPlan(done.ref, inverse.action, inverse.input)
                }
            }
            ActionEvent.Check -> mutable.value.notice?.let { notice ->
                takeAway()
                if (leftId == null) onCheck(notice.toCheck)
            }
            ActionEvent.DismissNotice -> takeAway()
            ActionEvent.NoticeExpired -> notices.next()
            ActionEvent.NoticeShown -> notices.seen()
        }
        closeIfDone()
    }

    /** The user tapped the notice on screen away; the next one that appears may meet the second tap of the same finger. */
    private fun takeAway() {
        tappedAway = mutable.value.notice != null
        notices.next()
    }

    /**
     * No Undo from the shell, none while an earlier one is not through its steps, which this one would drop without a word,
     * and none in the moment after its notice appeared where the user just tapped: that tap was meant for the one before,
     * also when the place was empty in between.
     */
    private fun takesUndo(): Boolean {
        val underway = undoing && (job?.isActive == true || mutable.value.step != null)
        val justAppeared = appearedAt?.let { it.elapsedNow() < SECOND_TAP } == true
        return leftId == null && !underway && !justAppeared
    }

    /** A typed confirmation is taken only once the server accepted the dry run of the same request. */
    private fun ActionStep.Confirm.accepts(): Boolean = friction !is Friction.TypedConfirmation || dryRun == DryRun.Accepted

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    private fun next(step: ActionStep?) {
        when (step) {
            is ActionStep.StillOut -> run {
                if (step.input == null) begin(step.ref, step.action, again = true) else prepareAndPlan(step.ref, step.action, step.input)
            }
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

    /** A write that still counts down makes room for the next action, and a notice says that it was not sent. */
    private fun replaceCountdown() {
        val write = cancellable ?: return
        write.job?.cancel()
        cancellable = null
        setStep(null)
        notices.post(ActionNotice.NotSent(write.pending.ref, write.pending.action, NotSentReason.REPLACED), ofWrite = true)
    }

    private suspend fun begin(ref: ObjectRef, action: StandardAction, again: Boolean = false) {
        pending = null
        prepared = null
        // A success's notice makes room; a failure or an unknown outcome stays until the user dismissed it.
        if (mutable.value.notice is ActionNotice.Done) notices.next()
        if (!again && warned(ref, action, input = null)) return
        setStep(ActionStep.Working(ref, action))
        steps.profile(cluster)?.let(::setCluster)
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
            StandardAction.DELETE -> if (ref.offersPropagation) {
                setStep(ActionStep.DeleteInput(ref))
            } else {
                prepareAndPlan(ref, action, ActionInput.DeleteWith(Propagation.BACKGROUND))
            }
            else -> prepareAndPlan(ref, action, ActionInput.None)
        }
    }

    /** Whether the same action is under way: then the step says so, and follows it from not sent to sent. */
    private suspend fun warned(ref: ObjectRef, action: StandardAction, input: ActionInput?): Boolean {
        var warned = false
        steps.writes.standing(key(ref, action)).takeWhile { it != null }.collect { standing ->
            warned = true
            setStep(ActionStep.StillOut(ref, action, sent = standing == WriteStanding.SENT, input = input))
        }
        return warned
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
                setCluster(plan.cluster)
                val pending = Pending(ref, action, ready, plan).also { pending = it }
                val confirm = ActionStep.Confirm(ref, action, WriteTarget.of(plan.cluster, ready.request), ready.facts, plan.friction)
                val implicit = confirmationWithoutSheet(plan.friction)
                when {
                    implicit != null -> send(pending, implicit)
                    plan.friction is Friction.TypedConfirmation -> dryRun(confirm, ready.request)
                    else -> setStep(confirm)
                }
            }
            is WritePlan.NeedsWriteWindow -> setStep(ActionStep.ReadOnly(ref, action, WriteTarget.of(plan.cluster, ready.request)))
            is WritePlan.Refused -> notice(ActionNotice.NotSent(ref, action, NotSentReason.REFUSED))
            is WritePlan.Failed -> notice(ActionNotice.Failed(ref, action, plan.failure))
        }
    }

    private suspend fun dryRun(confirm: ActionStep.Confirm, request: ActionRequest) {
        setStep(confirm.copy(dryRun = DryRun.Running))
        val answer = steps.preview(cluster, request)
        setStep(
            if (answer == WriteProgress.RequiresWriteWindow) {
                // The window closed since the plan: the dry run needs it as the write does.
                ActionStep.ReadOnly(confirm.ref, confirm.action, confirm.target)
            } else {
                confirm.copy(dryRun = dryRunOf(answer))
            },
        )
    }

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

    /** Hands [pending] to the app: from here on it is a confirmed write, and [pending] confirms nothing more. */
    private fun send(pending: Pending, confirmation: Confirmation, cancelFor: Duration = Duration.ZERO) {
        this.pending = null
        val write = Write(pending)
        cancellable = write
        write.job = steps.writes.launch(key(pending.ref, pending.action)) { carryOut(write, confirmation, cancelFor, it) }
    }

    // detekt: ensureActive() throws our own cancellation again, before anything else.
    @Suppress("SuspendFunSwallowedCancellation")
    private suspend fun carryOut(write: Write, confirmation: Confirmation, cancelFor: Duration, onSent: () -> Unit) {
        val ref = write.pending.ref
        val action = write.pending.action
        val request = write.pending.ready.request
        val facts = write.pending.ready.facts
        val target = WriteTarget.of(write.pending.plan.cluster, request)
        val undo = write.pending.ready.inverse.takeIf { write.pending.plan.friction == Friction.UndoSnackbar }
        coroutineScope {
            var ticker: Job? = null
            // What escapes the gate (the phone's storage, for example) must not end the app in the middle of a write.
            try {
                steps.send(cluster, request, confirmation, cancelFor).collect { progress ->
                    when (progress) {
                        is WriteProgress.Confirmed -> if (progress.sendsIn > Duration.ZERO) {
                            val mark = time.markNow()
                            ticker = launch {
                                while (cancellable === write) {
                                    val left = (progress.sendsIn - mark.elapsedNow()).coerceAtLeast(Duration.ZERO)
                                    setStep(ActionStep.Counting(ref, action, target, facts, left, progress.sendsIn))
                                    if (left == Duration.ZERO) break
                                    delay(TICK)
                                }
                            }
                        } else {
                            onItsWay(write, sent = false)
                        }
                        WriteProgress.Sending -> {
                            ticker?.cancel()
                            onSent()
                            onItsWay(write, sent = true)
                        }
                        is WriteProgress.Finished -> ended(write, outcome(ref, action, facts, target, progress.result, undo))
                        WriteProgress.RequiresWriteWindow -> if (cancellable === write && leftId == null) {
                            cancellable = null
                            setStep(ActionStep.ReadOnly(ref, action, target))
                        } else {
                            ended(write, ActionNotice.NotSent(ref, action, NotSentReason.LAPSED))
                        }
                        is WriteProgress.Rejected -> ended(write, ActionNotice.NotSent(ref, action, NotSentReason.REFUSED))
                        is WriteProgress.Refused -> ended(write, ActionNotice.NotSent(ref, action, notSentReasonOf(progress.reason)))
                    }
                }
            } catch (_: Exception) {
                // Our own cancellation goes on before anything else.
                currentCoroutineContext().ensureActive()
                val outcome = if (write.sent) {
                    WriteResult.Unknown(UnknownReason.SENDER_ERROR)
                } else {
                    WriteResult.Failed(KubeFailure.LocalData(saving = true))
                }
                ended(write, outcome(ref, action, facts, target, outcome, undo))
            } finally {
                ticker?.cancel()
            }
        }
    }

    /** Out of everybody's hands: its step closes, and it shows as on its way, [sent] or not yet, until the answer comes. */
    private fun onItsWay(write: Write, sent: Boolean) {
        release(write)
        show(write, SendingAction(write.pending.ref, write.pending.action, sent))
    }

    private fun show(write: Write, sending: SendingAction?) {
        val before = write.sending
        write.sending = sending
        mutable.update { it.copy(sending = (if (before == null) it.sending else it.sending - before) + listOfNotNull(sending)) }
    }

    private fun ended(write: Write, notice: ActionNotice) {
        release(write)
        show(write, null)
        notices.post(notice, ofWrite = true)
    }

    private fun release(write: Write) {
        if (cancellable !== write) return
        cancellable = null
        setStep(null)
    }

    /**
     * The screen came on the display or left it, for good or below another one. While it is away, [ConfirmedWrites] has
     * what the user confirmed and has not seen the end of; a sheet, an Undo and what was seen wait for the screen.
     */
    fun onScreen(shown: Boolean) {
        if (gone || shown == (leftId == null)) return
        val id = leftId ?: steps.writes.nextId()
        if (shown) {
            leftId = null
            notices.back()
            steps.writes.finished(id)
        } else {
            leftId = id
            notices.hide()
            val left = mutable.map { state ->
                val counting = state.step as? ActionStep.Counting
                LeftWrites.Standard(id, cluster, state.copy(step = counting, notice = state.notice?.withoutUndo()))
            }
            steps.writes.handOver(LeftFlow(id, left) { event -> if (event is LeftWriteEvent.Standard) onEvent(event.event) })
        }
    }

    private fun screenGone() {
        onScreen(false)
        gone = true
        pending = null
        prepared = null
        notices.forget()
        mutable.update { it.copy(step = it.step as? ActionStep.Counting) }
        closeIfDone()
    }

    private fun isDone(): Boolean = cancellable == null && notices.isEmpty && mutable.value.sending.isEmpty()

    private fun closeIfDone() {
        leftId?.takeIf { gone && isDone() }?.let(steps.writes::finished)
    }

    private fun key(ref: ObjectRef, action: StandardAction) = ConfirmedWrites.Key(cluster, ref, action.name)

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

    /** Takes the change [edit] of a text field. The number counts also when the step has no use for the text any more. */
    private fun typed(edit: Int, change: (ActionStep?) -> ActionStep?) =
        mutable.update { it.copy(step = change(it.step) ?: it.step, typed = maxOf(it.typed, edit)) }

    private fun setStep(step: ActionStep?) = mutable.update { it.copy(step = step) }

    private fun setCluster(profile: ClusterProfile) = mutable.update { it.copy(cluster = profile) }

    /** The action on screen ended before anything was confirmed: its step closes. */
    private fun notice(notice: ActionNotice) {
        pending = null
        prepared = null
        setStep(null)
        notices.post(notice, ofWrite = false)
    }

    private companion object {
        val TICK = 100.milliseconds
    }
}

/** What Check opens: the Job a run now may have made, else the object itself. */
internal val ActionNotice.toCheck: ObjectRef get() = (this as? ActionNotice.Unknown)?.job ?: ref

/** An undo is a new action of a screen; the shell shows how a write ended and offers none. */
private fun ActionNotice.withoutUndo(): ActionNotice = if (this is ActionNotice.Done) copy(undo = null) else this

/** The guard's reasons at the send: all but the odd one mean that the confirmation no longer held. */
internal fun notSentReasonOf(reason: Redemption.Reason): NotSentReason = when (reason) {
    Redemption.Reason.EXPIRED, Redemption.Reason.CANCELLED, Redemption.Reason.WINDOW_CLOSED -> NotSentReason.LAPSED
    Redemption.Reason.UNKNOWN_OR_USED, Redemption.Reason.NOT_YET_SENDABLE, Redemption.Reason.MISMATCH,
    Redemption.Reason.RISK_CHANGED,
    -> NotSentReason.REFUSED
}
