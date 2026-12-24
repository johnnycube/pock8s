package io.github.johnnycube.pock8s.ui.action

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.PreviewWrite
import io.github.johnnycube.pock8s.domain.usecase.write.ReadRolloutHistory
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WindowRequest
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/** What [ActionFlow] asks of the domain, one use case each; a test answers with a fake. */
interface ActionSteps {
    /** The app's owner of what the user confirmed: a write goes on, and is told of, when its screen is gone. */
    val writes: ConfirmedWrites

    /** The stored profile of [cluster], which every notice names; null when it is gone. */
    suspend fun profile(cluster: ClusterId): ClusterProfile?

    /** The object as the cluster has it now, for the input of a scale or an edit. */
    suspend fun read(cluster: ClusterId, ref: ObjectRef): ObjectState

    suspend fun history(cluster: ClusterId, ref: ObjectRef): Outcome<List<RolloutRevision>>

    suspend fun prepare(cluster: ClusterId, ref: ObjectRef, action: StandardAction, input: ActionInput): ActionPreparation

    suspend fun plan(cluster: ClusterId, request: ActionRequest): WritePlan

    suspend fun preview(cluster: ClusterId, request: ActionRequest): WriteProgress

    /** [cancelFor] asks for more time to cancel than the guard gives (`WriteGate`); zero asks for none. */
    fun send(cluster: ClusterId, request: ActionRequest, confirmation: Confirmation, cancelFor: Duration): Flow<WriteProgress>

    suspend fun openWindow(cluster: ClusterId): WindowAnswer
}

/** How asking for a write window ended, as the flow needs it. */
enum class WindowAnswer {
    OPENED,

    /** The user dismissed the prompt; the read-only notice stays. */
    CANCELLED,

    /** The proof was refused or the prompt failed. */
    NOT_OPENED,
}

/**
 * The use cases of the standard actions, as the app graph provides them to the list and the detail. Every write goes
 * through [PlanWrite], [PreviewWrite] and [WriteGate]; nothing here reaches a port.
 */
class StandardActionUseCases(
    private val observeObject: ObserveObject,
    private val readRolloutHistory: ReadRolloutHistory,
    private val prepareAction: PrepareAction,
    private val planWrite: PlanWrite,
    private val previewWrite: PreviewWrite,
    private val writeGate: WriteGate,
    private val requestWriteWindow: RequestWriteWindow,
    private val observeClusters: ObserveClusters,
    override val writes: ConfirmedWrites,
) : ActionSteps {
    override suspend fun profile(cluster: ClusterId): ClusterProfile? =
        observeClusters().first().firstOrNull { it.id == cluster }?.profile

    override suspend fun read(cluster: ClusterId, ref: ObjectRef): ObjectState =
        withTimeoutOrNull(PrepareAction.READ_WAIT) { observeObject(cluster, ref).first { it !is ObjectState.Loading } }
            ?: ObjectState.Failed(KubeFailure.Timeout)

    override suspend fun history(cluster: ClusterId, ref: ObjectRef): Outcome<List<RolloutRevision>> = readRolloutHistory(cluster, ref)

    override suspend fun prepare(cluster: ClusterId, ref: ObjectRef, action: StandardAction, input: ActionInput): ActionPreparation =
        prepareAction(cluster, ref, action, input)

    override suspend fun plan(cluster: ClusterId, request: ActionRequest): WritePlan = planWrite(cluster, request)

    override suspend fun preview(cluster: ClusterId, request: ActionRequest): WriteProgress = previewWrite(cluster, request)

    override fun send(
        cluster: ClusterId,
        request: ActionRequest,
        confirmation: Confirmation,
        cancelFor: Duration,
    ): Flow<WriteProgress> = writeGate(cluster, request, confirmation, cancelFor)

    override suspend fun openWindow(cluster: ClusterId): WindowAnswer = when (requestWriteWindow(cluster)) {
        is WindowRequest.Opened -> WindowAnswer.OPENED
        WindowRequest.Cancelled -> WindowAnswer.CANCELLED
        WindowRequest.ProofRejected, is WindowRequest.Failed -> WindowAnswer.NOT_OPENED
    }
}
