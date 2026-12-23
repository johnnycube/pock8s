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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
    suspend fun prepare(cluster: ClusterId, ref: ObjectRef, actionId: String): DescriptorActionPreparation

    suspend fun preview(cluster: ClusterId, action: PreparedDescriptorAction): DescriptorActionPreview

    fun run(cluster: ClusterId, preview: DescriptorActionPreview.Ready, confirmation: Confirmation): Flow<WriteProgress>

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
) : PackActionSteps {
    override suspend fun prepare(cluster: ClusterId, ref: ObjectRef, actionId: String): DescriptorActionPreparation =
        prepareAction(cluster, ref, actionId)

    override suspend fun preview(cluster: ClusterId, action: PreparedDescriptorAction): DescriptorActionPreview =
        previewAction(cluster, action)

    override fun run(cluster: ClusterId, preview: DescriptorActionPreview.Ready, confirmation: Confirmation): Flow<WriteProgress> =
        runAction(cluster, preview, confirmation)

    override suspend fun openWindow(cluster: ClusterId): WindowAnswer = when (requestWriteWindow(cluster)) {
        is WindowRequest.Opened -> WindowAnswer.OPENED
        WindowRequest.Cancelled -> WindowAnswer.CANCELLED
        WindowRequest.ProofRejected, is WindowRequest.Failed -> WindowAnswer.NOT_OPENED
    }

    override suspend fun profile(cluster: ClusterId): ClusterProfile? =
        observeClusters().first().firstOrNull { it.id == cluster }?.profile
}

/** Where a pack's action stands on screen: the step the user is in, and the notice of the last one. */
@Immutable
data class PackActionState(val step: PackStep? = null, val notice: PackNotice? = null)

/** One step of a pack's action. Each names the object and the action's label, the pack's own words. */
@Immutable
sealed interface PackStep {
    val ref: ObjectRef
    val label: String

    /** Reading the object and rendering its one call. */
    data class Working(override val ref: ObjectRef, override val label: String) : PackStep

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

    /** No answer came back; it may be asked again. */
    data object Unanswered : PackDryRun

    /**
     * The dry run no longer confirms the send: the app locked or went to the background since, or it is older than a
     * receipt may be (`ActionGuard.DRY_RUN_AGAIN`). Nothing was sent; it has to run again.
     */
    data object Stale : PackDryRun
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
    data class NotSent(override val ref: ObjectRef, override val label: String, val windowNotOpened: Boolean = false) : PackNotice
}

sealed interface PackEvent {
    /** The user picked the action [id], labelled [label] by its pack. */
    data class Start(val id: String, val label: String) : PackEvent

    /** The confirmation the sheet made (`WriteConfirmation`); taken only after the dry run was accepted. */
    data class Confirmed(val confirmation: Confirmation) : PackEvent

    /** Prepares and dry-runs again: after no answer, or after the dry run went stale. */
    data object DryRunAgain : PackEvent

    data object Cancel : PackEvent

    data object OpenWindow : PackEvent

    data object DismissNotice : PackEvent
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
    private var job: Job? = null

    fun onEvent(event: PackEvent) {
        val step = mutable.value.step
        when (event) {
            is PackEvent.Start -> {
                actionId = event.id
                // A success's notice makes room; a failure stays until the user dismissed it.
                if (mutable.value.notice is PackNotice.Done) mutable.update { it.copy(notice = null) }
                launch { begin(event.id, event.label, keepCall = null) }
            }
            is PackEvent.Confirmed -> {
                val ready = preview
                if (step is PackStep.Confirm && step.confirmable && ready != null) {
                    // One confirmation per dry run: a second tap while this one is on its way finds no preview and does
                    // nothing, so it never cancels the send under way nor asks the gate for a second permit (A4b review).
                    preview = null
                    launch { send(step, ready, event.confirmation) }
                }
            }
            PackEvent.DryRunAgain -> {
                val id = actionId
                val again = step is PackStep.Confirm && (step.dryRun == PackDryRun.Unanswered || step.dryRun == PackDryRun.Stale)
                if (id != null && again) launch { begin(id, step.label, keepCall = step) }
            }
            PackEvent.Cancel -> {
                job?.cancel()
                preview = null
                setStep(null)
            }
            PackEvent.OpenWindow -> if (step is PackStep.ReadOnly) launch { openWindow(step) }
            PackEvent.DismissNotice -> mutable.update { it.copy(notice = null) }
        }
    }

    private fun launch(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    /** Prepares and dry-runs [id]; [keepCall] keeps the sheet up while it prepares again. */
    private suspend fun begin(id: String, label: String, keepCall: PackStep.Confirm?) {
        preview = null
        setStep(keepCall?.copy(dryRun = PackDryRun.Running, friction = null, receipt = null) ?: PackStep.Working(ref, label))
        val prepared = when (val preparation = steps.prepare(cluster, ref, id)) {
            is DescriptorActionPreparation.Ready -> preparation.action
            is DescriptorActionPreparation.Refused -> return notice(PackNotice.Refused(ref, label, preparation.refusal))
            DescriptorActionPreparation.Gone -> return notice(PackNotice.Gone(ref, label))
            is DescriptorActionPreparation.Failed -> return notice(PackNotice.Failed(ref, label, preparation.failure))
        }
        val head = keepCall?.target ?: steps.profile(cluster)?.let { WriteTarget.of(it, prepared.call) }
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
                val target = confirm.target ?: return notice(PackNotice.NotSent(ref, confirm.label))
                pendingConfirm = confirm
                setStep(PackStep.ReadOnly(ref, confirm.label, target))
            }
            is DescriptorActionPreview.Rejected -> setStep(confirm.copy(dryRun = PackDryRun.Stopped(answer.reason)))
            is DescriptorActionPreview.Refused -> setStep(
                confirm.copy(dryRun = if (answer.failure.unanswered()) PackDryRun.Unanswered else PackDryRun.Refused(answer.failure)),
            )
            is DescriptorActionPreview.NotFinished -> setStep(confirm.copy(dryRun = PackDryRun.Unanswered))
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
            WindowAnswer.NOT_OPENED -> notice(PackNotice.NotSent(step.ref, step.label, windowNotOpened = true))
        }
    }

    private suspend fun send(confirm: PackStep.Confirm, ready: DescriptorActionPreview.Ready, confirmation: Confirmation) {
        val target = confirm.target ?: WriteTarget.of(ready.cluster, confirm.call)
        var ticker: Job? = null
        val sending = currentCoroutineContext()[Job]
        try {
            steps.run(cluster, ready, confirmation).collect { progress ->
                when (progress) {
                    is WriteProgress.Confirmed -> if (progress.sendsIn > Duration.ZERO) {
                        val mark = time.markNow()
                        ticker = scope.launch {
                            while (true) {
                                val left = (progress.sendsIn - mark.elapsedNow()).coerceAtLeast(Duration.ZERO)
                                setStep(PackStep.Counting(ref, confirm.label, target, left, progress.sendsIn))
                                if (left == Duration.ZERO) break
                                delay(TICK)
                            }
                        }
                    }
                    WriteProgress.Sending -> {
                        ticker?.cancel()
                        setStep(null)
                        // Out of the screen's hands: Cancel no longer cancels this collector.
                        if (job === sending) job = null
                    }
                    is WriteProgress.Finished -> notice(outcome(confirm.label, target, progress.result))
                    WriteProgress.RequiresWriteWindow -> {
                        preview = null
                        setStep(confirm.copy(dryRun = PackDryRun.Stale, friction = null, receipt = null))
                    }
                    is WriteProgress.Rejected -> if (progress.reason == ActionGuard.DRY_RUN_AGAIN) {
                        // The lock, the background or ten minutes: said in words, and the dry run is offered again.
                        preview = null
                        setStep(confirm.copy(dryRun = PackDryRun.Stale, friction = null, receipt = null))
                    } else {
                        notice(PackNotice.NotSent(ref, confirm.label))
                    }
                    is WriteProgress.Refused -> notice(PackNotice.NotSent(ref, confirm.label))
                }
            }
        } finally {
            ticker?.cancel()
        }
    }

    private fun outcome(label: String, target: WriteTarget, result: WriteResult): PackNotice = when (result) {
        is WriteResult.Accepted -> PackNotice.Done(ref, label, result.pending)
        is WriteResult.Failed -> PackNotice.Failed(ref, label, result.failure)
        is WriteResult.Unknown -> PackNotice.Unknown(ref, label, target)
        WriteResult.TicketRefused, WriteResult.Lapsed, WriteResult.LapsedAfterAttempt, WriteResult.ServerChanged,
        is WriteResult.Unsupported,
        ->
            PackNotice.NotSent(ref, label)
    }

    private fun KubeFailure.unanswered(): Boolean = this == KubeFailure.Timeout || this is KubeFailure.Unreachable

    private fun setStep(step: PackStep?) = mutable.update { it.copy(step = step) }

    private fun notice(notice: PackNotice) {
        preview = null
        mutable.update { it.copy(step = null, notice = notice) }
    }

    private companion object {
        val TICK = 100.milliseconds
    }
}
