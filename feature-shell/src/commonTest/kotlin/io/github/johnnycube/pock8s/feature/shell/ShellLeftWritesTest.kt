package io.github.johnnycube.pock8s.feature.shell

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.github.johnnycube.pock8s.feature.shell.ShellHarness
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.PROD
import io.github.johnnycube.pock8s.ui.action.ActionEvent
import io.github.johnnycube.pock8s.ui.action.ActionFlow
import io.github.johnnycube.pock8s.ui.action.ActionNotice
import io.github.johnnycube.pock8s.ui.action.ActionSteps
import io.github.johnnycube.pock8s.ui.action.ConfirmedWrites
import io.github.johnnycube.pock8s.ui.action.LeftWriteEvent
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.action.WindowAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/** The writes whose screen is not on the display, in the shell's ViewModel (1.0 review C1 and C2, fix review W1). */
@OptIn(ExperimentalCoroutinesApi::class)
class ShellLeftWritesTest {
    @Test
    fun `the shell says how a write of a screen that is gone ended until it is dismissed`() = runTest(UnconfinedTestDispatcher()) {
        val harness = ShellHarness(writes = ConfirmedWrites(backgroundScope))
        val viewModel = harness.viewModel(backgroundScope)
        backgroundScope.launch { viewModel.writes.collect {} }
        // One on a cluster that was removed since is nobody's any more.
        for (cluster in listOf(ShellHarness.PROD.id, ClusterId("removed"))) {
            val screen = Job()
            val flow = ActionFlow(cluster, AcceptingSteps(harness.writes), CoroutineScope(backgroundScope.coroutineContext + screen))
            flow.start(ObjectRef(GroupKind.NODE, null, "node-1"), StandardAction.CORDON)
            assertNotNull(flow.state.value.notice)
            assertTrue(viewModel.writes.value.none { it.cluster == cluster }, "its own screen says it")
            screen.cancel()
        }
        val left = assertIs<LeftWrites.Standard>(viewModel.writes.value.single())
        assertEquals(ShellHarness.PROD.id, left.cluster)
        assertIs<ActionNotice.Done>(left.state.notice)
        viewModel.onIntent(ShellIntent.Write(LeftWriteEvent.Standard(left.id, ActionEvent.DismissNotice)))
        assertTrue(viewModel.writes.value.isEmpty())
    }

    /** The steps of a standard action that the cluster accepts at once. */
    private class AcceptingSteps(override val writes: ConfirmedWrites) : ActionSteps {
        private val request =
            StandardFixtures.request(StandardAction.CORDON.verb, GroupKind.NODE, null, "node-1", StandardChange.Unschedulable(true))

        override suspend fun read(cluster: ClusterId, ref: ObjectRef): ObjectState = ObjectState.Loading

        override suspend fun history(cluster: ClusterId, ref: ObjectRef): Outcome<List<RolloutRevision>> = Outcome.Success(emptyList())

        override suspend fun prepare(cluster: ClusterId, ref: ObjectRef, action: StandardAction, input: ActionInput): ActionPreparation =
            ActionPreparation.Ready(request, ActionFacts(action), null)

        override suspend fun plan(cluster: ClusterId, request: ActionRequest): WritePlan =
            WritePlan.Ready(ShellHarness.PROD.profile, request, RiskTier.T1_REVERSIBLE, Friction.UndoSnackbar, Duration.ZERO)

        override suspend fun preview(cluster: ClusterId, request: ActionRequest): WriteProgress = WriteProgress.RequiresWriteWindow

        override fun send(
            cluster: ClusterId,
            request: ActionRequest,
            confirmation: Confirmation,
            cancelFor: Duration,
        ): Flow<WriteProgress> =
            flowOf(WriteProgress.Sending, WriteProgress.Finished(WriteResult.Accepted()))

        override suspend fun openWindow(cluster: ClusterId): WindowAnswer = WindowAnswer.CANCELLED

        override suspend fun profile(cluster: ClusterId): ClusterProfile? = null
    }
}
