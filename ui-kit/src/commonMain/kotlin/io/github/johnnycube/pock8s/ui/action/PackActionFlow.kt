package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.DryRunReceipt
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreparedDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WindowRequest
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * The steps of a built-in pack's action, as the app graph provides them: the domain's use cases and nothing else. Every
 * write goes through `PrepareDescriptorAction`, `PreviewDescriptorAction` (`PlanWrite` and `PreviewWrite`) and
 * `RunDescriptorAction` (`WriteGate`); nothing here reaches a port or builds a request.
 */
interface PackActionSteps {
    /** The app's owner of what the user confirmed: a write goes on, and is told of, when its screen is gone. */
    val writes: ConfirmedWrites

    suspend fun prepare(cluster: ClusterId, ref: ObjectRef, actionId: String): DescriptorActionPreparation

    suspend fun preview(cluster: ClusterId, action: PreparedDescriptorAction): DescriptorActionPreview

    /** [cancelFor] asks for more time to cancel than the guard gives (`WriteGate`); zero asks for none. */
    fun run(
        cluster: ClusterId,
        preview: DescriptorActionPreview.Ready,
        confirmation: Confirmation,
        cancelFor: Duration,
    ): Flow<WriteProgress>

    suspend fun openWindow(cluster: ClusterId): WindowAnswer

    /** The stored profile of [cluster], for the sheet's head before the dry run answered; null when it is gone. */
    suspend fun profile(cluster: ClusterId): ClusterProfile?
}

/** [PackActionSteps] on the domain's use cases (0.5 step A4b). */
class PackActionUseCases(
    private val prepareAction: PrepareDescriptorAction,
    private val previewAction: PreviewDescriptorAction,
    private val runAction: RunDescriptorAction,
    private val requestWriteWindow: RequestWriteWindow,
    private val observeClusters: ObserveClusters,
    override val writes: ConfirmedWrites,
) : PackActionSteps {
    override suspend fun prepare(cluster: ClusterId, ref: ObjectRef, actionId: String): DescriptorActionPreparation =
        prepareAction(cluster, ref, actionId)

    override suspend fun preview(cluster: ClusterId, action: PreparedDescriptorAction): DescriptorActionPreview =
        previewAction(cluster, action)

    override fun run(
        cluster: ClusterId,
        preview: DescriptorActionPreview.Ready,
        confirmation: Confirmation,
        cancelFor: Duration,
    ): Flow<WriteProgress> = runAction(cluster, preview, confirmation, cancelFor)

    override suspend fun openWindow(cluster: ClusterId): WindowAnswer = when (requestWriteWindow(cluster)) {
        is WindowRequest.Opened -> WindowAnswer.OPENED
        WindowRequest.Cancelled -> WindowAnswer.CANCELLED
        WindowRequest.ProofRejected, is WindowRequest.Failed -> WindowAnswer.NOT_OPENED
    }

    override suspend fun profile(cluster: ClusterId): ClusterProfile? =
        observeClusters().first().firstOrNull { it.id == cluster }?.profile
}

/**
 * Where a pack's actions stand on screen: the step the user is in, the notice of the last one, the calls that went out
 * and have no answer yet, and the stored profile of the cluster, which every notice names (null until it was read).
 */
@Immutable
data class PackActionState(
    val step: PackStep? = null,
    val notice: PackNotice? = null,
    val sending: List<SendingPackAction> = emptyList(),
    val cluster: ClusterProfile? = null,
)

/** A pack's confirmed action without an answer yet; not [sent] while the cluster's session is still being opened. */
@Immutable
data class SendingPackAction(val ref: ObjectRef, val label: String, val sent: Boolean)

/** One step of a pack's action. Each names the object and the action's label, the pack's own words. */
@Immutable
sealed interface PackStep {
    val ref: ObjectRef
    val label: String

    /** Reading the object and rendering its one call. */
    data class Working(override val ref: ObjectRef, override val label: String) : PackStep

    /**
     * The same action [id] on the same object is under way: [sent] and without an answer, or not sent yet, as while it
     * counts down. Started again, it may run twice. The user decides ([PackEvent.StartAgain]), and what goes on passes the
     * dry run and the gate like any other.
     */
    data class StillOut(override val ref: ObjectRef, override val label: String, val id: String, val sent: Boolean) : PackStep

    /**
     * The confirmation: [call] is the prepared request's ([PreparedDescriptorAction.call]), shown on every run. The
     * button opens only with [dryRun] [PackDryRun.Accepted]; then [friction] and [receipt] are the preview's, which the
     * guard decided for exactly this request. [target] is null only while the cluster's profile is being read.
     */
    data class Confirm(
        override val ref: ObjectRef,
        override val label: String,
        val target: WriteTarget?,
        val call: CallPreview,
        val dryRun: PackDryRun,
        val friction: Friction? = null,
        val receipt: DryRunReceipt? = null,
    ) : PackStep {
        val confirmable: Boolean get() = dryRun == PackDryRun.Accepted && friction != null
    }

    /** The cluster is read-only right now; a fresh authentication opens its write window. */
    data class ReadOnly(override val ref: ObjectRef, override val label: String, val target: WriteTarget) : PackStep

    /** Confirmed and waiting its cancel delay; Cancel still stops it. */
    data class Counting(
        override val ref: ObjectRef,
        override val label: String,
        val target: WriteTarget,
        val remaining: Duration,
        val total: Duration,
    ) : PackStep
}

/** The dry run of the one call. Only [Accepted] opens the confirmation. */
@Immutable
sealed interface PackDryRun {
    data object Running : PackDryRun

    data object Accepted : PackDryRun

    /** The server refused it; nothing was changed. */
    data class Refused(val failure: KubeFailure) : PackDryRun

    /** The guard did not let it proceed; [reason] is the guard's sentence. */
    data class Stopped(val reason: String) : PackDryRun

    /** It ended before the server judged the call, for example without a login; it may be asked again. */
    data class Failed(val failure: KubeFailure) : PackDryRun

    /** It never went out, so the server said nothing (review M10); a lapsed one may be asked again. */
    data class NotSent(val reason: NotSentReason) : PackDryRun

    /** No answer came back; it may be asked again. */
    data object Unanswered : PackDryRun

    /**
     * The dry run no longer confirms the send: the app locked or went to the background since, or it is older than a
     * receipt may be (`ActionGuard.DRY_RUN_AGAIN`). Nothing was sent; it has to run again.
     */
    data object Stale : PackDryRun

    /** Whether asking once more can end differently. */
    val canAskAgain: Boolean
        get() = when (this) {
            Unanswered, Stale, is Failed -> true
            is NotSent -> DryRun.NotSent(reason).canAskAgain
            Running, Accepted, is Refused, is Stopped -> false
        }
}

/** How the last pack action ended, shown below the screen until dismissed (a success goes by itself). */
@Immutable
sealed interface PackNotice {
    val ref: ObjectRef
    val label: String

    data class Done(override val ref: ObjectRef, override val label: String, val pending: Boolean) : PackNotice

    /** The domain refused to prepare it; [refusal] is a code, its words are ui-kit's. Nothing was sent. */
    data class Refused(override val ref: ObjectRef, override val label: String, val refusal: PlanRefusal) : PackNotice

    data class Gone(override val ref: ObjectRef, override val label: String) : PackNotice

    data class Failed(override val ref: ObjectRef, override val label: String, val failure: KubeFailure) : PackNotice

    /** The answer never came back: it may have been applied. */
    data class Unknown(override val ref: ObjectRef, override val label: String, val target: WriteTarget) : PackNotice

    /** Not sent: the guard or the confirmation said no, or the write window did not open. */
    data class NotSent(override val ref: ObjectRef, override val label: String, val reason: NotSentReason) : PackNotice
}

sealed interface PackEvent {
    /** The user picked the action [id], labelled [label] by its pack. */
    data class Start(val id: String, val label: String) : PackEvent

    /** The confirmation the sheet made (`WriteConfirmation`); taken only after the dry run was accepted. */
    data class Confirmed(
        val confirmation: Confirmation,
        /** More time to cancel than the guard gives, for a person who set longer times to act; zero asks for none. */
        val cancelFor: Duration = Duration.ZERO,
    ) : PackEvent

    /** Goes on after [PackStep.StillOut]. */
    data object StartAgain : PackEvent

    /** Prepares and dry-runs again, after a dry run that [PackDryRun.canAskAgain]. */
    data object DryRunAgain : PackEvent

    data object Cancel : PackEvent

    data object OpenWindow : PackEvent

    data object DismissNotice : PackEvent

    /** The notice is on screen, so the user can know it: the shell does not say it again once the screen is gone. */
    data object NoticeShown : PackEvent
}

/**
 * A built-in pack's actions on one object (0.5 design, section 5; step A4b). A tap prepares the one call, the sheet
 * shows it at once with the dry run running, and the button opens once the server accepted that dry run; the guard's
 * friction decides how it is confirmed (a T3 call asks for the object's name; Flux's reviewed actions are T2, a sheet).
 * The confirmation goes with the preview to `RunDescriptorAction`, which sends exactly the request the dry run sent, or
 * nothing.
 *
 * It never decides what is allowed: `PrepareDescriptorAction` vets the call, `PlanWrite` and the dry run tier it,
 * `WriteGate` decides again. A preview made before a lock or a trip to the background, or more than ten minutes ago, is
 * refused at the send with `DRY_RUN_AGAIN`: the sheet says so in words and offers the dry run again, which prepares the
 * call anew from the object as the cluster has it then. Nothing is retried by itself.
 *
 * What the user confirmed is the app's to finish, not the screen's ([ConfirmedWrites]), as for a standard action.
 */
class PackActionFlow(
    private val cluster: ClusterId,
    private val ref: ObjectRef,
    private val steps: PackActionSteps,
    private val scope: CoroutineScope,
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val mutable = MutableStateFlow(PackActionState())
    val state: StateFlow<PackActionState> = mutable.asStateFlow()

    private var actionId: String? = null
    private var preview: DescriptorActionPreview.Ready? = null

    /** The step on screen's own work: preparing and the dry run. It ends with the screen. */
    private var job: Job? = null

    /** The confirmed call that can still be cancelled: its step is the one on screen. */
    private var cancellable: Call? = null
    private val notices = NoticeQueue<PackNotice> { notice -> mutable.update { it.copy(notice = notice) } }

    /** The number [ConfirmedWrites] knows this flow by while its screen is not on the display; null while it is. */
    private var leftId: Int? = null

    /** The screen does not come back. */
    private var gone = false

    private class Call(val confirm: PackStep.Confirm) {
        var job: Job? = null

        /** Shown as on its way; null while it counts down or once it ended. */
        var sending: SendingPackAction? = null
        val sent: Boolean get() = sending?.sent == true
    }

    init {
        scope.whenScreenGoes(::screenGone)
    }

    fun onEvent(event: PackEvent) {
        val step = mutable.value.step
        when (event) {
            is PackEvent.Start -> {
                replaceCountdown()
                // A success's notice makes room; a failure stays until the user dismissed it.
                if (mutable.value.notice is PackNotice.Done) notices.next()
                actionId = event.id
                launch {
                    preview = null
                    if (!warned(event.id, event.label)) begin(event.id, event.label, keepCall = null)
                }
            }
            PackEvent.StartAgain -> if (step is PackStep.StillOut) launch { begin(step.id, step.label, keepCall = null) }
            is PackEvent.Confirmed -> {
                val ready = preview
                val id = actionId
                if (step is PackStep.Confirm && step.confirmable && ready != null && id != null) {
                    // One confirmation per dry run: a second tap while this one is on its way finds no preview and does
                    // nothing, so it never cancels the send under way nor asks the gate for a second permit (A4b review).
                    preview = null
                    val call = Call(step)
                    cancellable = call
                    call.job = steps.writes.launch(key(id)) { carryOut(call, ready, event, it) }
                }
            }
            PackEvent.DryRunAgain -> {
                val id = actionId
                if (id != null && step is PackStep.Confirm && step.dryRun.canAskAgain) launch { begin(id, step.label, keepCall = step) }
            }
            PackEvent.Cancel -> {
                job?.cancel()
                cancellable?.job?.cancel()
                cancellable = null
                preview = null
                setStep(null)
            }
            PackEvent.OpenWindow -> if (step is PackStep.ReadOnly) launch { openWindow(step) }
            PackEvent.DismissNotice -> notices.next()
            PackEvent.NoticeShown -> notices.seen()
        }
        closeIfDone()
    }

    private fun launch(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    /** A call that still counts down makes room for the next action, and a notice says that it was not sent. */
    private fun replaceCountdown() {
        val call = cancellable ?: return
        call.job?.cancel()
        cancellable = null
        setStep(null)
        notices.post(PackNotice.NotSent(ref, call.confirm.label, NotSentReason.REPLACED), ofWrite = true)
    }

    /** Whether the same action is under way: then the step says so, and follows it from not sent to sent. */
    private suspend fun warned(id: String, label: String): Boolean {
        var warned = false
        steps.writes.standing(key(id)).takeWhile { it != null }.collect { standing ->
            warned = true
            setStep(PackStep.StillOut(ref, label, id, sent = standing == WriteStanding.SENT))
        }
        return warned
    }

    /** Prepares and dry-runs [id]; [keepCall] keeps the sheet up while it prepares again. */
    private suspend fun begin(id: String, label: String, keepCall: PackStep.Confirm?) {
        preview = null
        setStep(keepCall?.copy(dryRun = PackDryRun.Running, friction = null, receipt = null) ?: PackStep.Working(ref, label))
        val profile = steps.profile(cluster)
        if (profile != null) mutable.update { it.copy(cluster = profile) }
        val prepared = when (val preparation = steps.prepare(cluster, ref, id)) {
            is DescriptorActionPreparation.Ready -> preparation.action
            is DescriptorActionPreparation.Refused -> return notice(PackNotice.Refused(ref, label, preparation.refusal))
            DescriptorActionPreparation.Gone -> return notice(PackNotice.Gone(ref, label))
            is DescriptorActionPreparation.Failed -> return notice(PackNotice.Failed(ref, label, preparation.failure))
        }
        val head = keepCall?.target ?: profile?.let { WriteTarget.of(it, prepared.call) }
        val confirm = PackStep.Confirm(ref, label, head, prepared.call, PackDryRun.Running)
        setStep(confirm)
        dryRun(confirm, prepared)
    }

    private suspend fun dryRun(confirm: PackStep.Confirm, prepared: PreparedDescriptorAction) {
        when (val answer = steps.preview(cluster, prepared)) {
            is DescriptorActionPreview.Ready -> {
                preview = answer
                val target = WriteTarget.of(answer.cluster, prepared.call)
                setStep(confirm.copy(target = target, dryRun = PackDryRun.Accepted, friction = answer.friction, receipt = answer.receipt))
            }
            DescriptorActionPreview.RequiresWriteWindow -> {
                val target = confirm.target ?: return notice(PackNotice.NotSent(ref, confirm.label, NotSentReason.WINDOW_NOT_OPENED))
                pendingConfirm = confirm
                setStep(PackStep.ReadOnly(ref, confirm.label, target))
            }
            is DescriptorActionPreview.Rejected -> setStep(confirm.copy(dryRun = PackDryRun.Stopped(answer.reason)))
            is DescriptorActionPreview.Refused -> setStep(confirm.copy(dryRun = dryRunOf(answer.failure).ofPack()))
            is DescriptorActionPreview.NotFinished -> {
                // An accepted create without its receipt cannot be confirmed: asked again, it may get one.
                val result = answer.result?.takeIf { it !is WriteResult.Accepted }
                setStep(confirm.copy(dryRun = result?.let { dryRunOf(WriteProgress.Finished(it)).ofPack() } ?: PackDryRun.Unanswered))
            }
        }
    }

    /** The confirmation while the read-only notice asks for a window. */
    private var pendingConfirm: PackStep.Confirm? = null

    private suspend fun openWindow(step: PackStep.ReadOnly) {
        when (steps.openWindow(cluster)) {
            WindowAnswer.OPENED -> {
                // Prepared again from the object as the cluster holds it now, as "Dry run again" does: the window may
                // have taken a while, and the dry run, and with it the friction, is of that fresh call (A4b review).
                val confirm = pendingConfirm ?: return
                val id = actionId ?: return
                pendingConfirm = null
                begin(id, confirm.label, keepCall = confirm)
            }
            WindowAnswer.CANCELLED -> Unit
            WindowAnswer.NOT_OPENED -> notice(PackNotice.NotSent(step.ref, step.label, NotSentReason.WINDOW_NOT_OPENED))
        }
    }

    // detekt: ensureActive() throws our own cancellation again, before anything else.
    @Suppress("SuspendFunSwallowedCancellation")
    private suspend fun carryOut(call: Call, ready: DescriptorActionPreview.Ready, confirmed: PackEvent.Confirmed, onSent: () -> Unit) {
        val confirm = call.confirm
        val target = confirm.target ?: WriteTarget.of(ready.cluster, confirm.call)
        coroutineScope {
            var ticker: Job? = null
            // What escapes the gate (the phone's storage, for example) must not end the app in the middle of a write.
            try {
                steps.run(cluster, ready, confirmed.confirmation, confirmed.cancelFor).collect { progress ->
                    when (progress) {
                        is WriteProgress.Confirmed -> if (progress.sendsIn > Duration.ZERO) {
                            val mark = time.markNow()
                            ticker = launch {
                                while (cancellable === call) {
                                    val left = (progress.sendsIn - mark.elapsedNow()).coerceAtLeast(Duration.ZERO)
                                    setStep(PackStep.Counting(ref, confirm.label, target, left, progress.sendsIn))
                                    if (left == Duration.ZERO) break
                                    delay(TICK)
                                }
                            }
                        } else {
                            onItsWay(call, sent = false)
                        }
                        WriteProgress.Sending -> {
                            ticker?.cancel()
                            onSent()
                            onItsWay(call, sent = true)
                        }
                        is WriteProgress.Finished -> ended(call, outcome(confirm.label, target, progress.result))
                        WriteProgress.RequiresWriteWindow -> stale(call)
                        is WriteProgress.Rejected -> if (progress.reason == ActionGuard.DRY_RUN_AGAIN) {
                            stale(call)
                        } else {
                            ended(call, PackNotice.NotSent(ref, confirm.label, NotSentReason.REFUSED))
                        }
                        is WriteProgress.Refused -> ended(call, PackNotice.NotSent(ref, confirm.label, notSentReasonOf(progress.reason)))
                    }
                }
            } catch (_: Exception) {
                // Our own cancellation goes on before anything else.
                currentCoroutineContext().ensureActive()
                val result = if (call.sent) {
                    WriteResult.Unknown(UnknownReason.SENDER_ERROR)
                } else {
                    WriteResult.Failed(KubeFailure.LocalData(saving = true))
                }
                ended(call, outcome(confirm.label, target, result))
            } finally {
                ticker?.cancel()
            }
        }
    }

    /** The lock, the background, a closed window or ten minutes: said in words, and the dry run is offered again. */
    private fun stale(call: Call) {
        if (cancellable !== call || leftId != null) return ended(call, PackNotice.NotSent(ref, call.confirm.label, NotSentReason.LAPSED))
        cancellable = null
        setStep(call.confirm.copy(dryRun = PackDryRun.Stale, friction = null, receipt = null))
    }

    /** Out of everybody's hands: its step closes, and it shows as on its way, [sent] or not yet, until the answer comes. */
    private fun onItsWay(call: Call, sent: Boolean) {
        release(call)
        show(call, SendingPackAction(ref, call.confirm.label, sent))
    }

    private fun show(call: Call, sending: SendingPackAction?) {
        val before = call.sending
        call.sending = sending
        mutable.update { it.copy(sending = (if (before == null) it.sending else it.sending - before) + listOfNotNull(sending)) }
    }

    private fun ended(call: Call, notice: PackNotice) {
        release(call)
        show(call, null)
        notices.post(notice, ofWrite = true)
    }

    private fun release(call: Call) {
        if (cancellable !== call) return
        cancellable = null
        setStep(null)
    }

    /** The screen came on the display or left it, for good or below another one, as [ActionFlow.onScreen]. */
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
            val left = mutable.map { LeftWrites.Pack(id, cluster, it.copy(step = it.step as? PackStep.Counting)) }
            steps.writes.handOver(LeftFlow(id, left) { event -> if (event is LeftWriteEvent.Pack) onEvent(event.event) })
        }
    }

    private fun screenGone() {
        onScreen(false)
        gone = true
        preview = null
        notices.forget()
        mutable.update { it.copy(step = it.step as? PackStep.Counting) }
        closeIfDone()
    }

    private fun isDone(): Boolean = cancellable == null && notices.isEmpty && mutable.value.sending.isEmpty()

    private fun closeIfDone() {
        leftId?.takeIf { gone && isDone() }?.let(steps.writes::finished)
    }

    private fun key(id: String) = ConfirmedWrites.Key(cluster, ref, id)

    private fun outcome(label: String, target: WriteTarget, result: WriteResult): PackNotice = when (result) {
        is WriteResult.Accepted -> PackNotice.Done(ref, label, result.pending)
        is WriteResult.Failed -> PackNotice.Failed(ref, label, result.failure)
        is WriteResult.Unknown -> PackNotice.Unknown(ref, label, target)
        WriteResult.TicketRefused, is WriteResult.Unsupported -> PackNotice.NotSent(ref, label, NotSentReason.REFUSED)
        WriteResult.Lapsed -> PackNotice.NotSent(ref, label, NotSentReason.LAPSED)
        WriteResult.LapsedAfterAttempt -> PackNotice.NotSent(ref, label, NotSentReason.LAPSED_AFTER_ATTEMPT)
        WriteResult.ServerChanged -> PackNotice.NotSent(ref, label, NotSentReason.SERVER_CHANGED)
    }

    private fun DryRun.ofPack(): PackDryRun = when (this) {
        DryRun.Running -> PackDryRun.Running
        DryRun.Accepted -> PackDryRun.Accepted
        DryRun.Unanswered -> PackDryRun.Unanswered
        is DryRun.Refused -> PackDryRun.Refused(failure)
        is DryRun.Failed -> PackDryRun.Failed(failure)
        is DryRun.NotSent -> PackDryRun.NotSent(reason)
    }

    private fun setStep(step: PackStep?) = mutable.update { it.copy(step = step) }

    /** The action on screen ended before anything was confirmed: its step closes. */
    private fun notice(notice: PackNotice) {
        preview = null
        setStep(null)
        notices.post(notice, ofWrite = false)
    }

    private companion object {
        val TICK = 100.milliseconds
    }
}
