package io.github.johnnycube.pock8s.ui.action

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.MetadataEdit
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.Field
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
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.InverseAction
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The steps of a standard action on screen against fake use cases: which confirmation goes to the gate for which
 * friction, the dry run before a typed name, the write window, the cancel delay, and how each outcome is reported.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ActionFlowTest {
    private val cluster = ClusterId("lab")
    private val lab = ClusterProfile(cluster, "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val node = ObjectRef(GroupKind.NODE, null, "node-1")
    private val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
    private val cordon =
        StandardFixtures.request(StandardAction.CORDON.verb, GroupKind.NODE, null, "node-1", StandardChange.Unschedulable(true))

    private class FakeSteps : ActionSteps {
        var objectState: ObjectState = ObjectState.Failed(KubeFailure.Timeout)
        var revisions: Outcome<List<RolloutRevision>> = Outcome.Success(emptyList())
        val prepared = mutableListOf<Pair<StandardAction, ActionInput>>()
        var preparation: (StandardAction, ActionInput) -> ActionPreparation = { _, _ -> ActionPreparation.Failed(KubeFailure.Timeout) }
        val plans = ArrayDeque<WritePlan>()
        var dryRun: WriteProgress = WriteProgress.Finished(WriteResult.Accepted())
        val confirmations = mutableListOf<Confirmation>()
        var progress: (Confirmation) -> Flow<WriteProgress> = { flow { emit(WriteProgress.Finished(WriteResult.Accepted())) } }
        var window: WindowAnswer = WindowAnswer.CANCELLED
        var previews = 0

        override suspend fun read(cluster: ClusterId, ref: ObjectRef): ObjectState = objectState

        override suspend fun history(cluster: ClusterId, ref: ObjectRef) = revisions

        override suspend fun prepare(cluster: ClusterId, ref: ObjectRef, action: StandardAction, input: ActionInput): ActionPreparation {
            prepared += action to input
            return preparation(action, input)
        }

        override suspend fun plan(cluster: ClusterId, request: ActionRequest): WritePlan = plans.removeFirst()

        override suspend fun preview(cluster: ClusterId, request: ActionRequest): WriteProgress {
            previews++
            return dryRun
        }

        override fun send(cluster: ClusterId, request: ActionRequest, confirmation: Confirmation): Flow<WriteProgress> {
            confirmations += confirmation
            return progress(confirmation)
        }

        override suspend fun openWindow(cluster: ClusterId): WindowAnswer = window
    }

    private fun TestScope.flowOf(steps: FakeSteps, checked: MutableList<ObjectRef> = mutableListOf()) =
        ActionFlow(cluster, steps, backgroundScope, testScheduler.timeSource, onCheck = { checked += it })

    private fun ready(request: ActionRequest, action: StandardAction, inverse: InverseAction? = null) =
        ActionPreparation.Ready(request, ActionFacts(action), inverse)

    private fun plan(request: ActionRequest, friction: Friction, tier: RiskTier = RiskTier.T1_REVERSIBLE, delay: Duration = Duration.ZERO) =
        WritePlan.Ready(lab, request, tier, friction, delay)

    private fun finished(result: WriteResult): (Confirmation) -> Flow<WriteProgress> = { _ ->
        flow {
            emit(WriteProgress.Confirmed(RiskTier.T1_REVERSIBLE, Duration.ZERO))
            emit(WriteProgress.Sending)
            emit(WriteProgress.Finished(result))
        }
    }

    @Test
    fun aT1ActionOffProductionRunsAtOnceAndOffersItsInverse() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        val uncordon = InverseAction(StandardAction.UNCORDON, ActionInput.None)
        steps.preparation = { action, _ -> ready(cordon, action, uncordon.takeIf { action == StandardAction.CORDON }) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = finished(WriteResult.Accepted())
        val flow = flowOf(steps)

        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(listOf<Confirmation>(Confirmation.Implicit()), steps.confirmations, "no sheet: the friction asks for none")
        val done = assertIs<ActionNotice.Done>(flow.state.value.notice)
        assertEquals(uncordon, done.undo)
        assertNull(flow.state.value.step)

        // Undo is a new action through the same steps, not a replay.
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        flow.onEvent(ActionEvent.Undo)
        runCurrent()
        assertEquals(listOf(StandardAction.CORDON, StandardAction.UNCORDON), steps.prepared.map { it.first })
        assertEquals(2, steps.confirmations.size)
    }

    @Test
    fun onProductionAT1ActionWaitsForTheHeldSheetAndOffersNoUndo() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        steps.plans += plan(cordon, Friction.ConfirmSheet(holdToConfirm = true))
        steps.progress = finished(WriteResult.Accepted())
        val flow = flowOf(steps)

        flow.start(node, StandardAction.CORDON)
        runCurrent()
        val confirm = assertIs<ActionStep.Confirm>(flow.state.value.step)
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true), confirm.friction)
        assertTrue(steps.confirmations.isEmpty(), "nothing goes out before the sheet")

        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = true)))
        runCurrent()
        assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = true)), steps.confirmations)
        assertNull(assertIs<ActionNotice.Done>(flow.state.value.notice).undo)
    }

    @Test
    fun aT3ActionOpensItsTypedNameOnlyAfterTheServerAcceptedTheDryRun() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        val labels = StandardFixtures.request(
            StandardAction.EDIT_LABELS.verb,
            GroupKind("example.com", "Gadget"),
            "shop",
            "blue",
            StandardChange.Metadata(MetadataField.LABELS, mapOf("a" to "b"), emptySet()),
        )
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "blue", false)
        steps.objectState = ObjectState.Ready(detail(ObjectRef(labels.target, "shop", "blue")))
        steps.preparation = { action, _ -> ready(labels, action) }
        steps.plans += plan(labels, typed, RiskTier.T3_DESTRUCTIVE_WIDE)
        val forbidden = KubeFailure.Server(403, "no")
        steps.dryRun = WriteProgress.Finished(WriteResult.Failed(forbidden))
        val flow = flowOf(steps)

        flow.start(ObjectRef(labels.target, "shop", "blue"), StandardAction.EDIT_LABELS)
        runCurrent()
        flow.onEvent(ActionEvent.LinesChanged("a=b"))
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(1, steps.previews)
        assertEquals(DryRun.Refused(forbidden), assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)
        // M4-2 review L7: the flow itself takes no typed name before the server accepted the dry run, whatever the screen.
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Typed("blue")))
        runCurrent()
        assertTrue(steps.confirmations.isEmpty(), "a typed name before an accepted dry run is ignored")

        steps.plans += plan(labels, typed, RiskTier.T3_DESTRUCTIVE_WIDE)
        steps.dryRun = WriteProgress.Finished(WriteResult.Accepted())
        flow.onEvent(ActionEvent.Cancel)
        flow.start(ObjectRef(labels.target, "shop", "blue"), StandardAction.EDIT_LABELS)
        runCurrent()
        flow.onEvent(ActionEvent.LinesChanged("a=b"))
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(DryRun.Accepted, assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)
        assertTrue(steps.confirmations.isEmpty())
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Typed("blue")))
        runCurrent()
        assertEquals(listOf<Confirmation>(Confirmation.Typed("blue")), steps.confirmations)
    }

    /** M4-2 review L7: a dry run without an answer is not a refusal; it may be asked again, and only then typed. */
    @Test
    fun aDryRunWithoutAnAnswerCanBeAskedAgain() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        val delete = ActionRequest(StandardAction.DELETE.verb, GroupKind.DEPLOYMENT, "shop", listOf("web"))
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", true)
        steps.preparation = { action, _ -> ready(delete, action) }
        steps.plans += plan(delete, typed, RiskTier.T3_DESTRUCTIVE_WIDE, 5.seconds)
        steps.dryRun = WriteProgress.Finished(WriteResult.Unknown(UnknownReason.CONNECTION_LOST))
        val flow = flowOf(steps)
        flow.start(web, StandardAction.DELETE)
        runCurrent()
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(DryRun.Unanswered, assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)
        steps.dryRun = WriteProgress.Finished(WriteResult.Failed(KubeFailure.Timeout))
        flow.onEvent(ActionEvent.RetryDryRun)
        runCurrent()
        assertEquals(DryRun.Unanswered, assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun, "a timeout is no answer either")
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Typed("web")))
        runCurrent()
        assertTrue(steps.confirmations.isEmpty())

        steps.dryRun = WriteProgress.Finished(WriteResult.Accepted())
        flow.onEvent(ActionEvent.RetryDryRun)
        runCurrent()
        assertEquals(3, steps.previews)
        assertEquals(DryRun.Accepted, assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)
        // An accepted or refused dry run is not asked again.
        flow.onEvent(ActionEvent.RetryDryRun)
        runCurrent()
        assertEquals(3, steps.previews)
    }

    /** M4-2 review L8: an unknown run now names the Job it may have made, and Check opens that Job. */
    @Test
    fun anUnknownRunNowNamesItsJobAndCheckOpensIt() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        val nightly = ObjectRef(GroupKind.CRON_JOB, "shop", "nightly")
        val run = StandardFixtures.request(
            StandardAction.RUN_NOW.verb,
            GroupKind.CRON_JOB,
            "shop",
            "nightly",
            StandardChange.RunJob("nightly-manual-a1b2c", "uid-nightly"),
        )
        steps.preparation = { action, _ ->
            ActionPreparation.Ready(run, ActionFacts(action, jobName = "nightly-manual-a1b2c"), null)
        }
        steps.plans += plan(run, Friction.ConfirmSheet(holdToConfirm = false), RiskTier.T2_DESTRUCTIVE_SMALL)
        steps.progress = finished(WriteResult.Unknown(UnknownReason.CONNECTION_LOST))
        val checked = mutableListOf<ObjectRef>()
        val flow = flowOf(steps, checked)
        flow.start(nightly, StandardAction.RUN_NOW)
        runCurrent()
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = false)))
        runCurrent()
        val job = ObjectRef(GroupKind.JOB, "shop", "nightly-manual-a1b2c")
        assertEquals(job, assertIs<ActionNotice.Unknown>(flow.state.value.notice).job)
        flow.onEvent(ActionEvent.Check)
        assertEquals(listOf(job), checked)
    }

    /**
     * M4-2 review L10: once a request went out, a second action does not cancel it, and its outcome is not lost: it
     * waits behind the notice on screen and leaves the second action's step alone.
     */
    @Test
    fun anOutcomeOfARequestThatWentOutIsKeptWhenAnotherActionStarts() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        val answer = CompletableDeferred<WriteResult>()
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = { _ ->
            flow {
                emit(WriteProgress.Sending)
                emit(WriteProgress.Finished(answer.await()))
            }
        }
        val flow = flowOf(steps)
        flow.start(node, StandardAction.CORDON)
        runCurrent()

        steps.objectState = ObjectState.Ready(detail(web))
        flow.start(web, StandardAction.SCALE)
        runCurrent()
        assertIs<ActionStep.ScaleInput>(flow.state.value.step)
        answer.complete(WriteResult.Unknown(UnknownReason.CONNECTION_LOST))
        runCurrent()
        assertEquals(node, assertIs<ActionNotice.Unknown>(flow.state.value.notice).ref, "the first outcome arrived")
        assertIs<ActionStep.ScaleInput>(flow.state.value.step, "the second action's step stays")

        // A failure stays when a third action starts; a later outcome waits behind it, in order.
        val conflict = KubeFailure.Server(409, "conflict")
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = finished(WriteResult.Failed(conflict))
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertIs<ActionNotice.Unknown>(flow.state.value.notice)
        flow.onEvent(ActionEvent.DismissNotice)
        assertEquals(ActionNotice.Failed(node, StandardAction.CORDON, conflict), flow.state.value.notice)
        flow.onEvent(ActionEvent.DismissNotice)
        assertNull(flow.state.value.notice)
    }

    @Test
    fun anUnknownOutcomeIsNeverSentAgainAndOffersCheck() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = finished(WriteResult.Unknown(UnknownReason.CONNECTION_LOST))
        val checked = mutableListOf<ObjectRef>()
        val flow = flowOf(steps, checked)

        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertIs<ActionNotice.Unknown>(flow.state.value.notice)
        flow.onEvent(ActionEvent.Undo)
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(1, steps.confirmations.size, "sent once")
        flow.onEvent(ActionEvent.Check)
        assertEquals(listOf(node), checked)
        assertNull(flow.state.value.notice)
    }

    /**
     * A write whose confirmation lapsed after the channel took it (the app locked, the window closed, it ran out while the
     * client waited) is a notice of its own, not "refused", and a dry run that met it is refused like any other.
     */
    @Test
    fun aLapsedConfirmationIsItsOwnNoticeAndRefusesTheDryRun() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = finished(WriteResult.Lapsed)
        val flow = flowOf(steps)
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(ActionNotice.NotSent(node, StandardAction.CORDON, NotSentReason.LAPSED), flow.state.value.notice)
        flow.onEvent(ActionEvent.DismissNotice)

        steps.progress = finished(WriteResult.LapsedAfterAttempt)
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(ActionNotice.NotSent(node, StandardAction.CORDON, NotSentReason.LAPSED_AFTER_ATTEMPT), flow.state.value.notice)
        flow.onEvent(ActionEvent.DismissNotice)

        steps.progress = finished(WriteResult.TicketRefused)
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(ActionNotice.NotSent(node, StandardAction.CORDON, NotSentReason.REFUSED), flow.state.value.notice, "a refused ticket")
        flow.onEvent(ActionEvent.DismissNotice)

        val labels = StandardFixtures.request(
            StandardAction.EDIT_LABELS.verb,
            GroupKind("example.com", "Gadget"),
            "shop",
            "blue",
            StandardChange.Metadata(MetadataField.LABELS, mapOf("a" to "b"), emptySet()),
        )
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "blue", false)
        steps.objectState = ObjectState.Ready(detail(ObjectRef(labels.target, "shop", "blue")))
        steps.preparation = { action, _ -> ready(labels, action) }
        steps.plans += plan(labels, typed, RiskTier.T3_DESTRUCTIVE_WIDE)
        steps.dryRun = WriteProgress.Finished(WriteResult.Lapsed)
        flow.start(ObjectRef(labels.target, "shop", "blue"), StandardAction.EDIT_LABELS)
        runCurrent()
        flow.onEvent(ActionEvent.LinesChanged("a=b"))
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(DryRun.Refused(null), assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)
    }

    /**
     * A2 review L6: a write the channel did not send because the session's server is not the confirmed one is a notice of
     * its own, and a dry run that met it is refused like any other.
     */
    @Test
    fun aServerThatChangedIsItsOwnNoticeAndRefusesTheDryRun() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = finished(WriteResult.ServerChanged)
        val flow = flowOf(steps)
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(ActionNotice.NotSent(node, StandardAction.CORDON, NotSentReason.SERVER_CHANGED), flow.state.value.notice)
        flow.onEvent(ActionEvent.DismissNotice)

        val labels = StandardFixtures.request(
            StandardAction.EDIT_LABELS.verb,
            GroupKind("example.com", "Gadget"),
            "shop",
            "blue",
            StandardChange.Metadata(MetadataField.LABELS, mapOf("a" to "b"), emptySet()),
        )
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "blue", false)
        steps.objectState = ObjectState.Ready(detail(ObjectRef(labels.target, "shop", "blue")))
        steps.preparation = { action, _ -> ready(labels, action) }
        steps.plans += plan(labels, typed, RiskTier.T3_DESTRUCTIVE_WIDE)
        steps.dryRun = WriteProgress.Finished(WriteResult.ServerChanged)
        flow.start(ObjectRef(labels.target, "shop", "blue"), StandardAction.EDIT_LABELS)
        runCurrent()
        flow.onEvent(ActionEvent.LinesChanged("a=b"))
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(DryRun.Refused(null), assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)
    }

    @Test
    fun aFailureAndARefusalAreReportedAsTheyAre() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        val conflict = KubeFailure.Server(409, "conflict")
        steps.progress = finished(WriteResult.Failed(conflict))
        val flow = flowOf(steps)
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(ActionNotice.Failed(node, StandardAction.CORDON, conflict), flow.state.value.notice)
        flow.onEvent(ActionEvent.DismissNotice)

        steps.preparation = { _, _ -> ActionPreparation.Refused(ActionPreparation.Reason.ALREADY_DONE) }
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(ActionNotice.NotSent(node, StandardAction.CORDON, NotSentReason.ALREADY_DONE), flow.state.value.notice)
        flow.onEvent(ActionEvent.DismissNotice)

        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += WritePlan.Refused("no")
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(ActionNotice.NotSent(node, StandardAction.CORDON, NotSentReason.REFUSED), flow.state.value.notice)
        assertEquals(1, steps.confirmations.size)
    }

    @Test
    fun aReadOnlyClusterAsksForTheWindowAndPlansAgainOnceItIsOpen() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += WritePlan.NeedsWriteWindow(lab)
        val flow = flowOf(steps)
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertIs<ActionStep.ReadOnly>(flow.state.value.step)

        // A dismissed prompt keeps the notice; nothing was planned again.
        flow.onEvent(ActionEvent.OpenWindow)
        runCurrent()
        assertIs<ActionStep.ReadOnly>(flow.state.value.step)

        steps.window = WindowAnswer.OPENED
        steps.plans += plan(cordon, Friction.ConfirmSheet(holdToConfirm = true))
        flow.onEvent(ActionEvent.OpenWindow)
        runCurrent()
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true), assertIs<ActionStep.Confirm>(flow.state.value.step).friction)
        assertEquals(1, steps.prepared.size, "the request read before is planned again, not prepared again")
    }

    @Test
    fun scaleStartsAtTheCountReadAndRefusesACountOutOfRange() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        steps.objectState = ObjectState.Ready(detail(web, replicas = "3"))
        steps.preparation = { _, _ -> ActionPreparation.Failed(KubeFailure.Timeout) }
        val flow = flowOf(steps)
        flow.start(web, StandardAction.SCALE)
        runCurrent()
        assertEquals(ActionStep.ScaleInput(web, "3", before = 3), flow.state.value.step)

        flow.onEvent(ActionEvent.CountChanged("20000"))
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(true, assertIs<ActionStep.ScaleInput>(flow.state.value.step).invalid)
        assertTrue(steps.prepared.isEmpty())

        flow.onEvent(ActionEvent.CountChanged("0"))
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(listOf<Pair<StandardAction, ActionInput>>(StandardAction.SCALE to ActionInput.Replicas(0)), steps.prepared)
    }

    @Test
    fun anEditWithALineThatIsNoChangeGoesBackToItsInput() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        val annotations = mapOf("note" to "x", SecretMasking.LAST_APPLIED to "{}")
        steps.objectState = ObjectState.Ready(detail(web, annotations = annotations))
        val refused = MetadataEdit.Refused(2, MetadataEdit.Problem.NOT_A_CHANGE)
        steps.preparation = { _, _ -> ActionPreparation.InvalidEdit(refused) }
        val flow = flowOf(steps)
        flow.start(web, StandardAction.EDIT_ANNOTATIONS)
        runCurrent()
        val input = assertIs<ActionStep.MetadataInput>(flow.state.value.step)
        assertEquals(mapOf("note" to "x"), input.current, "the masked annotation is not shown")
        flow.onEvent(ActionEvent.LinesChanged("a=b\nnonsense"))
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        val back = assertIs<ActionStep.MetadataInput>(flow.state.value.step)
        assertEquals(refused, back.problem)
        assertEquals("a=b\nnonsense", back.text)
    }

    @Test
    fun undoOffersTheEarlierRevisionsAndNothingWhenThereIsNone() = runTest(timeout = 10.seconds) {
        val steps = FakeSteps()
        val current = RolloutRevision(3, "web-c", null, listOf("web:3"), null, current = true)
        val earlier = RolloutRevision(2, "web-b", null, listOf("web:2"), "deploy 2", current = false)
        steps.revisions = Outcome.Success(listOf(current, earlier))
        val flow = flowOf(steps)
        flow.start(web, StandardAction.UNDO_ROLLOUT)
        runCurrent()
        assertEquals(2L, assertIs<ActionStep.UndoInput>(flow.state.value.step).chosen)

        steps.revisions = Outcome.Success(listOf(current))
        flow.start(web, StandardAction.UNDO_ROLLOUT)
        runCurrent()
        assertEquals(ActionNotice.NotSent(web, StandardAction.UNDO_ROLLOUT, NotSentReason.NO_SUCH_REVISION), flow.state.value.notice)
    }

    @Test
    fun aDeleteCountsDownAndCancelStopsIt() = runTest(timeout = 30.seconds) {
        val steps = FakeSteps()
        val delete = ActionRequest(
            StandardAction.DELETE.verb,
            GroupKind.DEPLOYMENT,
            "shop",
            listOf("web"),
        )
        steps.preparation = { action, _ -> ready(delete, action) }
        steps.plans += plan(delete, Friction.ConfirmSheet(holdToConfirm = false), RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds)
        var reachedSend = false
        var completed = false
        steps.progress = { _ ->
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds))
                delay(5.seconds)
                reachedSend = true
                emit(WriteProgress.Sending)
                emit(WriteProgress.Finished(WriteResult.Accepted()))
            }.onCompletion { completed = true }
        }
        val flow = flowOf(steps)
        flow.start(web, StandardAction.DELETE)
        runCurrent()
        assertIs<ActionStep.DeleteInput>(flow.state.value.step)
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = false)))
        runCurrent()
        advanceTimeBy(2.seconds)
        runCurrent()
        val counting = assertIs<ActionStep.Counting>(flow.state.value.step)
        assertTrue(counting.remaining in 2.9.seconds..3.seconds, "${counting.remaining}")

        flow.onEvent(ActionEvent.Cancel)
        advanceTimeBy(10.seconds)
        runCurrent()
        assertTrue(completed && !reachedSend, "the gate's collection was cancelled before it sent")
        assertNull(flow.state.value.step)
        assertNull(flow.state.value.notice)
    }

    private fun detail(
        ref: ObjectRef,
        replicas: String? = null,
        annotations: Map<String, String> = emptyMap(),
    ): ObjectDetail = ObjectDetail(
        ref = ref,
        uid = "uid-${ref.name}",
        resourceVersion = "1",
        annotations = annotations,
        content = FieldNode.Fields(
            listOfNotNull(replicas?.let { Field("spec", FieldNode.Fields(listOf(Field("replicas", FieldNode.Numeric(it))))) }),
        ),
    )
}
