package io.github.johnnycube.pock8s.ui.action

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.MetadataEdit
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.Propagation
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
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

    private inner class FakeSteps(override val writes: ConfirmedWrites) : ActionSteps {
        var objectState: ObjectState = ObjectState.Failed(KubeFailure.Timeout)
        var revisions: Outcome<List<RolloutRevision>> = Outcome.Success(emptyList())
        val prepared = mutableListOf<Pair<StandardAction, ActionInput>>()
        var preparation: (StandardAction, ActionInput) -> ActionPreparation = { _, _ -> ActionPreparation.Failed(KubeFailure.Timeout) }
        var onPrepare: suspend () -> Unit = {}
        val plans = ArrayDeque<WritePlan>()
        var dryRun: WriteProgress = WriteProgress.Finished(WriteResult.Accepted())
        val confirmations = mutableListOf<Confirmation>()
        var progress: (Confirmation) -> Flow<WriteProgress> = { flow { emit(WriteProgress.Finished(WriteResult.Accepted())) } }
        var window: WindowAnswer = WindowAnswer.CANCELLED
        var previews = 0
        var cancelFor = Duration.ZERO

        override suspend fun read(cluster: ClusterId, ref: ObjectRef): ObjectState = objectState

        override suspend fun history(cluster: ClusterId, ref: ObjectRef) = revisions

        override suspend fun prepare(cluster: ClusterId, ref: ObjectRef, action: StandardAction, input: ActionInput): ActionPreparation {
            prepared += action to input
            onPrepare()
            return preparation(action, input)
        }

        override suspend fun plan(cluster: ClusterId, request: ActionRequest): WritePlan = plans.removeFirst()

        override suspend fun preview(cluster: ClusterId, request: ActionRequest): WriteProgress {
            previews++
            return dryRun
        }

        override fun send(
            cluster: ClusterId,
            request: ActionRequest,
            confirmation: Confirmation,
            cancelFor: Duration,
        ): Flow<WriteProgress> {
            confirmations += confirmation
            this.cancelFor = cancelFor
            return progress(confirmation)
        }

        override suspend fun openWindow(cluster: ClusterId): WindowAnswer = window

        override suspend fun profile(cluster: ClusterId): ClusterProfile = lab
    }

    /** The app's scope is the test's; a screen's own ends when the test says so ([Screen]). */
    private fun TestScope.fakeSteps() = FakeSteps(ConfirmedWrites(backgroundScope))

    /** A flow on a screen that can go, as a list or a detail does on Back. */
    private inner class Screen(test: TestScope, steps: FakeSteps) {
        private val job = Job(test.backgroundScope.coroutineContext[Job])
        val flow = ActionFlow(cluster, steps, CoroutineScope(test.backgroundScope.coroutineContext + job), test.testScheduler.timeSource)

        fun goes() = job.cancel()
    }

    /** What the shell is given, as it is now. */
    private fun TestScope.leftOf(steps: FakeSteps): () -> List<ActionFlowState> {
        var left = emptyList<LeftWrites>()
        backgroundScope.launch { steps.writes.left.collect { left = it } }
        return {
            runCurrent()
            left.map { assertIs<LeftWrites.Standard>(it).state }
        }
    }

    private val delete = ActionRequest(StandardAction.DELETE.verb, GroupKind.DEPLOYMENT, "shop", listOf("web"))

    /** Deletes web up to its confirmation, on a gate that counts five seconds down and then waits for [answer]. */
    private fun TestScope.confirmDelete(flow: ActionFlow, steps: FakeSteps, answer: Deferred<WriteResult>, sent: () -> Unit = {}) {
        steps.preparation = { action, _ -> ready(delete, action) }
        steps.plans += plan(delete, Friction.ConfirmSheet(holdToConfirm = false), RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds)
        steps.progress = { _ ->
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds))
                delay(5.seconds)
                emit(WriteProgress.Sending)
                sent()
                emit(WriteProgress.Finished(answer.await()))
            }
        }
        flow.start(web, StandardAction.DELETE)
        runCurrent()
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = false)))
        runCurrent()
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
        val steps = fakeSteps()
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
        flow.undo()
        runCurrent()
        assertEquals(listOf(StandardAction.CORDON, StandardAction.UNCORDON), steps.prepared.map { it.first })
        assertEquals(2, steps.confirmations.size)
    }

    @Test
    fun onProductionAT1ActionWaitsForTheHeldSheetAndOffersNoUndo() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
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

    /** The setting changes how the hold is answered, not the tier: no dry run comes before it, as none does for the hold. */
    @Test
    fun aTypedHoldRunsNoDryRunAndSendsWithTheTypedText() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        val name = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, node.name, showOwnedObjectCounts = true)
        steps.plans += plan(cordon, Friction.ConfirmSheet(holdToConfirm = true, typed = name))
        steps.progress = finished(WriteResult.Accepted())
        val flow = flowOf(steps)

        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertNull(assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun, "no dry run")
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Typed(node.name)))
        runCurrent()
        assertEquals(listOf<Confirmation>(Confirmation.Typed(node.name)), steps.confirmations)
        assertIs<ActionNotice.Done>(flow.state.value.notice)
    }

    @Test
    fun aT3ActionOpensItsTypedNameOnlyAfterTheServerAcceptedTheDryRun() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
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
        // The flow itself takes no typed name before the server accepted the dry run, whatever the screen.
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

    /** A dry run without an answer is not a refusal; it may be asked again, and only then typed. */
    @Test
    fun aDryRunWithoutAnAnswerCanBeAskedAgain() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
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

    /** An unknown run now names the Job it may have made, and Check opens that Job. */
    @Test
    fun anUnknownRunNowNamesItsJobAndCheckOpensIt() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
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
     * Once a request went out, a second action does not cancel it, and its outcome is not lost: it waits behind the
     * notice on screen and leaves the second action's step alone.
     */
    @Test
    fun anOutcomeOfARequestThatWentOutIsKeptWhenAnotherActionStarts() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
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
        val steps = fakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = finished(WriteResult.Unknown(UnknownReason.CONNECTION_LOST))
        val checked = mutableListOf<ObjectRef>()
        val flow = flowOf(steps, checked)

        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertIs<ActionNotice.Unknown>(flow.state.value.notice)
        val uncordon = InverseAction(StandardAction.UNCORDON, ActionInput.None)
        flow.onEvent(ActionEvent.Undo(ActionNotice.Done(node, StandardAction.CORDON, ActionFacts(StandardAction.CORDON), false, uncordon)))
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(1, steps.confirmations.size, "sent once")
        flow.onEvent(ActionEvent.Check)
        assertEquals(listOf(node), checked)
        assertNull(flow.state.value.notice)
    }

    /**
     * A write whose confirmation lapsed after the channel took it (the app locked, the window closed, it ran out while the
     * client waited) is a notice of its own, not "refused", and a dry run that met it was not sent either.
     */
    @Test
    fun aLapsedConfirmationIsItsOwnNoticeAndKeepsTheDryRunFromGoing() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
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
        assertEquals(DryRun.NotSent(NotSentReason.LAPSED), assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)
    }

    /**
     * A write the channel did not send because the session's server is not the confirmed one is a notice of its own,
     * and a dry run that met it was not sent either.
     */
    @Test
    fun aServerThatChangedIsItsOwnNoticeAndKeepsTheDryRunFromGoing() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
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
        assertEquals(DryRun.NotSent(NotSentReason.SERVER_CHANGED), assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)
    }

    @Test
    fun aFailureAndARefusalAreReportedAsTheyAre() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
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
        val steps = fakeSteps()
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
        val steps = fakeSteps()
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
        val steps = fakeSteps()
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
        val steps = fakeSteps()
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
        val steps = fakeSteps()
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

    /** Back during the countdown neither stops the delete nor hides it. */
    @Test
    fun aConfirmedDeleteOutlivesItsScreenAndEndsInTheShell() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val left = leftOf(steps)
        val screen = Screen(this, steps)
        val answer = CompletableDeferred<WriteResult>()
        var sent = 0
        confirmDelete(screen.flow, steps, answer) { sent++ }
        assertTrue(left().isEmpty(), "its own screen shows it")
        screen.goes()
        assertIs<ActionStep.Counting>(left().single().step)
        assertEquals(lab, left().single().cluster)

        advanceTimeBy(6.seconds)
        assertEquals(listOf(SendingAction(web, StandardAction.DELETE, sent = true)), left().single().sending)
        assertEquals(1, sent)
        assertNull(left().single().step)
        val failure = KubeFailure.Server(409, "conflict")
        answer.complete(WriteResult.Failed(failure))
        assertEquals(ActionNotice.Failed(web, StandardAction.DELETE, failure), left().single().notice)

        actInTheShell(steps)
        assertTrue(left().isEmpty())
        assertEquals(1, steps.confirmations.size, "sent once, for one confirmation")
    }

    private suspend fun actInTheShell(steps: FakeSteps, event: ActionEvent = ActionEvent.DismissNotice) =
        steps.writes.onEvent(LeftWriteEvent.Standard(steps.writes.left.first().single().id, event))

    /** The answer of a write that was on its way when its screen went is not lost. */
    @Test
    fun anUnknownOutcomeAfterTheScreenWentIsSaidInTheShell() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val left = leftOf(steps)
        val screen = Screen(this, steps)
        val answer = CompletableDeferred<WriteResult>()
        confirmDelete(screen.flow, steps, answer)
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(
            listOf(SendingAction(web, StandardAction.DELETE, sent = true)),
            screen.flow.state.value.sending,
            "the screen says it is on its way",
        )
        screen.goes()
        assertEquals(1, left().single().sending.size)
        answer.complete(WriteResult.Unknown(UnknownReason.CONNECTION_LOST))
        assertEquals(web, assertIs<ActionNotice.Unknown>(left().single().notice).toCheck)
        actInTheShell(steps, ActionEvent.Check)
        assertTrue(left().isEmpty())
    }

    @Test
    fun theShellCancelsWhatStillCountsDown() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val left = leftOf(steps)
        val screen = Screen(this, steps)
        var sent = 0
        confirmDelete(screen.flow, steps, CompletableDeferred()) { sent++ }
        screen.goes()
        assertIs<ActionStep.Counting>(left().single().step)
        actInTheShell(steps, ActionEvent.Cancel)
        advanceTimeBy(10.seconds)
        assertTrue(left().isEmpty())
        assertEquals(0, sent)
    }

    /** The shell repeats nothing the user saw, takes over no sheet, and offers no Undo: that is a new action of its screen. */
    @Test
    fun theShellSaysOnlyWhatNobodySaw() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val left = leftOf(steps)
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        steps.progress = finished(WriteResult.Accepted())

        val seen = Screen(this, steps)
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        seen.flow.start(node, StandardAction.CORDON)
        runCurrent()
        seen.flow.onEvent(ActionEvent.NoticeShown)
        seen.goes()
        assertTrue(left().isEmpty(), "seen on its screen")

        val sheet = Screen(this, steps)
        steps.plans += plan(cordon, Friction.ConfirmSheet(holdToConfirm = true))
        sheet.flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertIs<ActionStep.Confirm>(sheet.flow.state.value.step)
        sheet.goes()
        assertTrue(left().isEmpty(), "never confirmed")
        sheet.flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = true)))
        runCurrent()
        assertEquals(1, steps.confirmations.size, "a screen that is gone confirms nothing")

        val unseen = Screen(this, steps)
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        unseen.flow.start(node, StandardAction.CORDON)
        runCurrent()
        val done = assertIs<ActionNotice.Done>(unseen.flow.state.value.notice)
        unseen.goes()
        assertNull(assertIs<ActionNotice.Done>(left().single().notice).undo)
        actInTheShell(steps, ActionEvent.Undo(done))
        runCurrent()
        assertEquals(2, steps.confirmations.size, "nothing is sent from the shell")
    }

    /** An outcome that waits behind another one offers no Undo either once its screen is gone. */
    @Test
    fun aQueuedSuccessOffersNoUndoOnceItsScreenIsGone() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val left = leftOf(steps)
        val screen = Screen(this, steps)
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        steps.progress = finished(WriteResult.Failed(KubeFailure.Timeout))
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        screen.flow.start(node, StandardAction.CORDON)
        runCurrent()
        screen.flow.onEvent(ActionEvent.NoticeShown)
        steps.progress = finished(WriteResult.Accepted())
        listOf("node-2", "node-3").forEach { name ->
            steps.plans += plan(cordon, Friction.UndoSnackbar)
            screen.flow.start(node.copy(name = name), StandardAction.CORDON)
            runCurrent()
        }
        screen.goes()
        listOf("node-2", "node-3").forEach { name ->
            val done = assertIs<ActionNotice.Done>(left().single().notice)
            assertEquals(name, done.ref.name)
            assertNull(done.undo, name)
            actInTheShell(steps)
        }
        assertTrue(left().isEmpty())
    }

    /** Undo sends its inverse once, however often it is tapped. */
    @Test
    fun aSecondTapOnUndoSendsNothingMore() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        steps.progress = finished(WriteResult.Accepted())
        repeat(3) { steps.plans += plan(cordon, Friction.UndoSnackbar) }
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        val answer = CompletableDeferred<WriteResult>()
        steps.progress = { _ ->
            flow {
                emit(WriteProgress.Sending)
                emit(WriteProgress.Finished(answer.await()))
            }
        }
        val done = assertIs<ActionNotice.Done>(flow.state.value.notice)
        repeat(2) {
            flow.onEvent(ActionEvent.Undo(done))
            runCurrent()
        }
        assertEquals(2, steps.confirmations.size, "the cordon and one uncordon")
        assertNull(flow.state.value.notice, "the Undo went with its tap")
    }

    /** Taps Undo on the notice that is on screen. */
    private fun ActionFlow.undo() = onEvent(ActionEvent.Undo(assertIs<ActionNotice.Done>(state.value.notice)))

    /** Cordons node-1 and node-2 behind the failure of node-0, which is on screen. */
    private fun TestScope.twoCordonsBehindAFailure(steps: FakeSteps): ActionFlow {
        val flow = flowOf(steps)
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        listOf("node-0", "node-1", "node-2").forEach { name ->
            steps.progress = finished(if (name == "node-0") WriteResult.Failed(KubeFailure.Timeout) else WriteResult.Accepted())
            steps.plans += plan(cordon, Friction.UndoSnackbar)
            flow.start(node.copy(name = name), StandardAction.CORDON)
            runCurrent()
        }
        assertIs<ActionNotice.Failed>(flow.state.value.notice)
        return flow
    }

    /** The next success takes the place of the one undone, and a double tap must not undo that one too. */
    @Test
    fun aDoubleTapOnUndoLeavesTheNextSuccessAlone() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = twoCordonsBehindAFailure(steps)
        flow.onEvent(ActionEvent.DismissNotice)
        val first = assertIs<ActionNotice.Done>(flow.state.value.notice)
        assertEquals("node-1", first.ref.name)
        flow.undo()
        runCurrent()
        assertEquals(3, steps.prepared.size, "the second tap of the one on Dismiss undoes nothing")
        assertEquals(first, flow.state.value.notice)

        advanceTimeBy(1.seconds)
        repeat(2) { steps.plans += plan(cordon, Friction.UndoSnackbar) }
        flow.undo()
        runCurrent()
        assertEquals("node-2", flow.state.value.notice?.ref?.name)
        flow.undo()
        advanceTimeBy(1.seconds)
        flow.onEvent(ActionEvent.Undo(first))
        runCurrent()
        assertEquals(4, steps.confirmations.size, "three cordons and the uncordon of node-1")
        assertEquals("node-2", flow.state.value.notice?.ref?.name, "still offered")

        flow.undo()
        runCurrent()
        assertEquals(5, steps.confirmations.size, "asked for by itself, it goes")
    }

    /** The undo's own success may appear in the empty place between the two taps of a double tap, which must not undo the undo. */
    @Test
    fun aDoubleTapOnUndoLeavesTheUndosOwnSuccessAlone() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        steps.preparation = { action, _ ->
            val back = if (action == StandardAction.CORDON) StandardAction.UNCORDON else StandardAction.CORDON
            ready(cordon, action, InverseAction(back, ActionInput.None))
        }
        steps.progress = finished(WriteResult.Accepted())
        repeat(4) { steps.plans += plan(cordon, Friction.UndoSnackbar) }
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        advanceTimeBy(1.seconds)

        flow.undo()
        runCurrent()
        assertEquals(StandardAction.UNCORDON, flow.state.value.notice?.action)
        flow.undo()
        runCurrent()
        assertEquals(2, steps.confirmations.size, "the cordon and its undo")

        advanceTimeBy(1.seconds)
        flow.undo()
        runCurrent()
        assertEquals(3, steps.confirmations.size, "asked for by itself, it goes")
    }

    /** An undo that takes longer than a double tap still ends under the finger of an impatient second tap. */
    @Test
    fun anUndoIsRefusedInTheMomentTheUndosOwnSuccessAppears() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        steps.progress = finished(WriteResult.Accepted())
        repeat(3) { steps.plans += plan(cordon, Friction.UndoSnackbar) }
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        val answer = CompletableDeferred<WriteResult>()
        steps.progress = { _ ->
            flow {
                emit(WriteProgress.Sending)
                emit(WriteProgress.Finished(answer.await()))
            }
        }
        flow.undo()
        advanceTimeBy(2.seconds)
        answer.complete(WriteResult.Accepted())
        runCurrent()
        flow.undo()
        runCurrent()
        assertEquals(2, steps.confirmations.size, "the cordon and its undo")
    }

    /** A finger may be on its way to the Undo of the notice whose time just ran out. */
    @Test
    fun aWaitingSuccessThatReplacesATimedOutOneRefusesUndoForAMoment() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = twoCordonsBehindAFailure(steps)
        flow.onEvent(ActionEvent.DismissNotice)
        advanceTimeBy(1.seconds)
        flow.onEvent(ActionEvent.NoticeExpired)
        assertEquals("node-2", flow.state.value.notice?.ref?.name)
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        advanceTimeBy(499.milliseconds)
        flow.undo()
        runCurrent()
        assertEquals(3, steps.confirmations.size, "the three cordons alone")
        assertEquals("node-2", flow.state.value.notice?.ref?.name, "still offered")

        advanceTimeBy(1.milliseconds)
        flow.undo()
        runCurrent()
        assertEquals(4, steps.confirmations.size, "after the moment, it goes")
    }

    /** The timer emptied the place, not a tap, so nothing is meant for an earlier notice. */
    @Test
    fun aSuccessThatComesLaterAfterATimedOutOneTakesUndoAtOnce() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        steps.progress = finished(WriteResult.Accepted())
        repeat(3) { steps.plans += plan(cordon, Friction.UndoSnackbar) }
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        flow.onEvent(ActionEvent.NoticeExpired)
        assertNull(flow.state.value.notice)
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        flow.undo()
        runCurrent()
        assertEquals(3, steps.confirmations.size, "two cordons and the undo")
    }

    /** An Undo that is still being prepared is not dropped for the next one. */
    @Test
    fun anUndoStillBeingPreparedIsNotDroppedForTheNextOne() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = twoCordonsBehindAFailure(steps)
        flow.onEvent(ActionEvent.DismissNotice)
        advanceTimeBy(1.seconds)
        val read = CompletableDeferred<Unit>()
        steps.onPrepare = { read.await() }
        repeat(2) { steps.plans += plan(cordon, Friction.UndoSnackbar) }
        flow.undo()
        advanceTimeBy(1.seconds)
        flow.undo()
        runCurrent()
        assertEquals(ActionStep.Working(node, StandardAction.UNCORDON), flow.state.value.step)
        read.complete(Unit)
        runCurrent()
        assertEquals(4, steps.confirmations.size, "the uncordon of node-1 went out")
        assertEquals("node-2", flow.state.value.notice?.ref?.name)
        flow.undo()
        runCurrent()
        assertEquals(5, steps.confirmations.size)
    }

    @Test
    fun aSecondTapOnTheConfirmationSendsNothingMore() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        confirmDelete(flow, steps, CompletableDeferred())
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = false)))
        runCurrent()
        advanceTimeBy(10.seconds)
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = false)))
        runCurrent()
        assertEquals(1, steps.confirmations.size)
    }

    /** Another action in place of a countdown says that the first was not sent. */
    @Test
    fun anotherActionInPlaceOfACountdownSaysSo() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        var sent = 0
        confirmDelete(flow, steps, CompletableDeferred()) { sent++ }
        steps.objectState = ObjectState.Ready(detail(web))
        flow.start(web, StandardAction.SCALE)
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(ActionNotice.NotSent(web, StandardAction.DELETE, NotSentReason.REPLACED), flow.state.value.notice)
        assertIs<ActionStep.ScaleInput>(flow.state.value.step)
        assertEquals(0, sent)
    }

    /** The same action on the same object while the first has no answer asks before it goes on. */
    @Test
    fun theSameActionAgainWhileTheFirstIsOutWarnsOnAnyScreen() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val screen = Screen(this, steps)
        val answer = CompletableDeferred<WriteResult>()
        confirmDelete(screen.flow, steps, answer)
        advanceTimeBy(6.seconds)
        runCurrent()
        screen.goes()

        val other = flowOf(steps)
        other.start(web, StandardAction.DELETE)
        runCurrent()
        assertEquals(ActionStep.StillOut(web, StandardAction.DELETE, sent = true), other.state.value.step)
        assertEquals(1, steps.confirmations.size)
        other.onEvent(ActionEvent.Next)
        runCurrent()
        assertIs<ActionStep.DeleteInput>(other.state.value.step, "the user decides, and the gate asks as ever")

        answer.complete(WriteResult.Accepted())
        runCurrent()
        other.start(web, StandardAction.DELETE)
        runCurrent()
        assertIs<ActionStep.DeleteInput>(other.state.value.step, "answered: nothing to warn of")
    }

    /** A delete that only counts down was not sent, and the step says so until it was. */
    @Test
    fun theSameActionAgainWhileTheFirstCountsDownSaysItWasNotSent() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val screen = Screen(this, steps)
        confirmDelete(screen.flow, steps, CompletableDeferred())
        screen.goes()
        val other = flowOf(steps)
        other.start(web, StandardAction.DELETE)
        runCurrent()
        assertEquals(ActionStep.StillOut(web, StandardAction.DELETE, sent = false), other.state.value.step)
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(ActionStep.StillOut(web, StandardAction.DELETE, sent = true), other.state.value.step)
        other.onEvent(ActionEvent.Next)
        runCurrent()
        assertIs<ActionStep.DeleteInput>(other.state.value.step)
    }

    /** A write without a wait is confirmed before the cluster's session is open, and sent only after it. */
    @Test
    fun aWriteWhoseSessionStillOpensIsNotSaidToBeSent() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        val session = CompletableDeferred<Unit>()
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = { _ ->
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T1_REVERSIBLE, Duration.ZERO))
                session.await()
                emit(WriteProgress.Sending)
                awaitCancellation()
            }
        }
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(listOf(SendingAction(node, StandardAction.CORDON, sent = false)), flow.state.value.sending)
        session.complete(Unit)
        runCurrent()
        assertEquals(listOf(SendingAction(node, StandardAction.CORDON, sent = true)), flow.state.value.sending)

        // The storage fails while the session opens: nothing was sent, so nothing is unknown.
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = { _ ->
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T1_REVERSIBLE, Duration.ZERO))
                error("disk")
            }
        }
        flow.start(node.copy(name = "node-2"), StandardAction.CORDON)
        runCurrent()
        assertIs<ActionNotice.Failed>(flow.state.value.notice)
    }

    /** An Undo whose inverse is under way from another screen warns, and goes on with what it knew. */
    @Test
    fun undoWarnsOfTheSameInverseUnderWay() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val back = ActionInput.Replicas(3)
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.SCALE, back)) }
        steps.progress = finished(WriteResult.Accepted())
        repeat(2) { steps.plans += plan(cordon, Friction.UndoSnackbar) }
        val flow = flowOf(steps)
        flow.start(web, StandardAction.RESTART)
        runCurrent()

        steps.writes.launch(ConfirmedWrites.Key(cluster, web, StandardAction.SCALE.name)) { sent ->
            sent()
            awaitCancellation()
        }
        flow.undo()
        runCurrent()
        assertEquals(ActionStep.StillOut(web, StandardAction.SCALE, sent = true, input = back), flow.state.value.step)
        assertEquals(1, steps.confirmations.size)
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        assertEquals(StandardAction.SCALE to back, steps.prepared.last(), "not asked for a count again")
        assertEquals(2, steps.confirmations.size)
    }

    /** A list below a detail still lives, but its countdown is out of sight: the shell shows it meanwhile. */
    @Test
    fun aScreenBelowAnotherOneHasItsWritesShownUntilItIsBack() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val left = leftOf(steps)
        val screen = Screen(this, steps)
        val answer = CompletableDeferred<WriteResult>()
        confirmDelete(screen.flow, steps, answer)
        screen.flow.onScreen(false)
        assertIs<ActionStep.Counting>(left().single().step)
        screen.flow.onScreen(true)
        assertTrue(left().isEmpty(), "said once: on its own screen")
        assertIs<ActionStep.Counting>(screen.flow.state.value.step)

        screen.flow.onScreen(false)
        advanceTimeBy(6.seconds)
        answer.complete(WriteResult.Unknown(UnknownReason.CONNECTION_LOST))
        assertIs<ActionNotice.Unknown>(left().single().notice)
        screen.flow.onEvent(ActionEvent.NoticeShown)
        assertIs<ActionNotice.Unknown>(left().single().notice, "shown until it is dismissed")
        screen.flow.onScreen(true)
        assertIs<ActionNotice.Unknown>(screen.flow.state.value.notice, "and on its own screen, as nobody dismissed it")

        // Seen there, it is not repeated, and waits for the screen.
        screen.flow.onScreen(false)
        assertTrue(left().isEmpty())
        screen.flow.onScreen(true)
        assertIs<ActionNotice.Unknown>(screen.flow.state.value.notice)
    }

    /** A sheet and an Undo are the screen's: they wait for it, and the shell offers neither. */
    @Test
    fun aHiddenScreenKeepsItsSheetAndItsUndo() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val left = leftOf(steps)
        val flow = flowOf(steps)
        steps.preparation = { action, _ -> ready(cordon, action, InverseAction(StandardAction.UNCORDON, ActionInput.None)) }
        steps.progress = finished(WriteResult.Accepted())
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        flow.start(node, StandardAction.CORDON)
        flow.onScreen(false)
        assertNull(assertIs<ActionNotice.Done>(left().single().notice).undo)
        flow.onScreen(true)
        assertNotNull(assertIs<ActionNotice.Done>(flow.state.value.notice).undo)
        flow.onEvent(ActionEvent.NoticeShown)

        steps.plans += plan(cordon, Friction.ConfirmSheet(holdToConfirm = true))
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        flow.onScreen(false)
        assertTrue(left().isEmpty())
        flow.onScreen(true)
        assertIs<ActionStep.Confirm>(flow.state.value.step)
    }

    /** An exception of the phone's storage ends as an outcome, not as a crash: known before the send, unknown after it. */
    @Test
    fun anExceptionEndsAsAnOutcome() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = { flow<WriteProgress> { error("disk") } }
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertEquals(ActionNotice.Failed(node, StandardAction.CORDON, KubeFailure.LocalData(saving = true)), flow.state.value.notice)
        flow.onEvent(ActionEvent.DismissNotice)

        steps.plans += plan(cordon, Friction.UndoSnackbar)
        steps.progress = {
            flow {
                emit(WriteProgress.Sending)
                error("disk")
            }
        }
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        assertIs<ActionNotice.Unknown>(flow.state.value.notice)
        assertTrue(flow.state.value.sending.isEmpty())
    }

    @Test
    fun theTimeToCancelReachesTheGate() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        steps.preparation = { action, _ -> ready(cordon, action) }
        steps.plans += plan(cordon, Friction.ConfirmSheet(holdToConfirm = true))
        flow.start(node, StandardAction.CORDON)
        runCurrent()
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = true), cancelFor = 30.seconds))
        runCurrent()
        assertEquals(30.seconds, steps.cancelFor)
    }

    /** What takes its content with it offers no "what it owns stays". */
    @Test
    fun whatTakesItsContentWithItOffersNoPropagation() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        val holders = listOf(
            ObjectRef(GroupKind.NAMESPACE, null, "shop"),
            ObjectRef(GroupKind("apiextensions.k8s.io", "CustomResourceDefinition"), null, "widgets.example.com"),
            ObjectRef(GroupKind("", "PersistentVolumeClaim"), "shop", "data"),
            ObjectRef(GroupKind("", "PersistentVolume"), null, "pv-1"),
        )
        for (ref in holders) {
            flow.start(ref, StandardAction.DELETE)
            runCurrent()
        }
        assertEquals(List(4) { StandardAction.DELETE }, steps.prepared.map { it.first })
        assertEquals(setOf<ActionInput>(ActionInput.DeleteWith(Propagation.BACKGROUND)), steps.prepared.map { it.second }.toSet())
        flow.start(node, StandardAction.DELETE)
        runCurrent()
        assertIs<ActionStep.DeleteInput>(flow.state.value.step)
    }

    /** A dry run that never went out is not the server's no; it can run again, or asks for the window. */
    @Test
    fun aDryRunThatNeverWentOutIsNotTheServersRefusal() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", true)
        steps.preparation = { action, _ -> ready(delete, action) }
        val flow = flowOf(steps)
        suspend fun answered(answer: WriteProgress): ActionStep? {
            steps.plans += plan(delete, typed, RiskTier.T3_DESTRUCTIVE_WIDE, 5.seconds)
            steps.dryRun = answer
            flow.start(web, StandardAction.DELETE)
            runCurrent()
            flow.onEvent(ActionEvent.Next)
            runCurrent()
            return flow.state.value.step
        }
        val answers = listOf(
            WriteProgress.Finished(WriteResult.Lapsed) to DryRun.NotSent(NotSentReason.LAPSED),
            WriteProgress.Finished(WriteResult.TicketRefused) to DryRun.NotSent(NotSentReason.LAPSED),
            WriteProgress.Finished(WriteResult.LapsedAfterAttempt) to DryRun.NotSent(NotSentReason.LAPSED_AFTER_ATTEMPT),
            WriteProgress.Finished(WriteResult.ServerChanged) to DryRun.NotSent(NotSentReason.SERVER_CHANGED),
            WriteProgress.Rejected("no") to DryRun.NotSent(NotSentReason.REFUSED),
            WriteProgress.Finished(WriteResult.Failed(KubeFailure.Unauthorized)) to DryRun.Failed(KubeFailure.Unauthorized),
        )
        for ((answer, expected) in answers) assertEquals(expected, assertIs<ActionStep.Confirm>(answered(answer)).dryRun)
        assertEquals(listOf(true, true, true, false, false, true), answers.map { it.second.canAskAgain })

        assertIs<ActionStep.Confirm>(answered(WriteProgress.Finished(WriteResult.Lapsed)))
        steps.dryRun = WriteProgress.Finished(WriteResult.Accepted())
        flow.onEvent(ActionEvent.RetryDryRun)
        runCurrent()
        assertEquals(DryRun.Accepted, assertIs<ActionStep.Confirm>(flow.state.value.step).dryRun)

        assertIs<ActionStep.ReadOnly>(answered(WriteProgress.RequiresWriteWindow))
        assertTrue(steps.confirmations.isEmpty())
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

    /**
     * Regression: a countdown that was cancelled stayed on the screen, frozen at "Goes out in 4 s". Whenever Cancel
     * comes, between two ticks or on one, no tick puts the card back. The ticks now end with the write; they used to
     * run in the screen's scope and asked nothing.
     */
    @Test
    fun aCancelledCountdownNeverComesBack() {
        listOf(0, 1, 99, 100, 101, 250, 999, 1000, 1001, 4950).forEach { after ->
            runTest(timeout = 30.seconds) {
                val steps = fakeSteps()
                val flow = flowOf(steps)
                confirmDelete(flow, steps, CompletableDeferred())
                advanceTimeBy(after.milliseconds)
                assertIs<ActionStep.Counting>(flow.state.value.step)
                flow.onEvent(ActionEvent.Cancel)
                val seen = mutableListOf<ActionStep?>()
                backgroundScope.launch { flow.state.collect { seen += it.step } }
                advanceTimeBy(10.seconds)
                runCurrent()
                assertEquals<List<ActionStep?>>(listOf(null), seen.distinct(), "cancelled after $after ms")
            }
        }
    }

    /**
     * The same where the write takes its time to end: the gate writes the cancelled row to the phone's storage before it
     * lets go. The ticks used to go on until then, and one put the card back.
     */
    @Test
    fun aCountdownWhoseWriteEndsSlowlyDoesNotComeBack() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        confirmDelete(flow, steps, CompletableDeferred())
        flow.onEvent(ActionEvent.Cancel)
        steps.progress = { _ ->
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds))
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { delay(700.milliseconds) }
                }
            }
        }
        steps.plans += plan(delete, Friction.ConfirmSheet(holdToConfirm = false), RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds)
        flow.start(web, StandardAction.DELETE)
        runCurrent()
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = false)))
        advanceTimeBy(950.milliseconds)
        assertIs<ActionStep.Counting>(flow.state.value.step)

        flow.onEvent(ActionEvent.Cancel)
        val seen = mutableListOf<ActionStep?>()
        backgroundScope.launch { flow.state.collect { seen += it.step } }
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals<List<ActionStep?>>(listOf(null), seen.distinct())
    }

    /** Between the tap that confirms and the gate's first word the sheet still stands: its Cancel stops the write too. */
    @Test
    fun cancelBeforeTheGateAnsweredStopsTheWrite() = runTest(timeout = 30.seconds) {
        val steps = fakeSteps()
        val flow = flowOf(steps)
        var sent = false
        steps.preparation = { action, _ -> ready(delete, action) }
        steps.plans += plan(delete, Friction.ConfirmSheet(holdToConfirm = false), RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds)
        steps.progress = { _ ->
            flow {
                delay(1.seconds)
                emit(WriteProgress.Confirmed(RiskTier.T2_DESTRUCTIVE_SMALL, 5.seconds))
                delay(5.seconds)
                emit(WriteProgress.Sending)
                sent = true
            }
        }
        flow.start(web, StandardAction.DELETE)
        runCurrent()
        flow.onEvent(ActionEvent.Next)
        runCurrent()
        flow.onEvent(ActionEvent.Confirmed(Confirmation.Sheet(held = false)))
        advanceTimeBy(500.milliseconds)
        assertIs<ActionStep.Confirm>(flow.state.value.step)
        flow.onEvent(ActionEvent.Cancel)
        val seen = mutableListOf<ActionStep?>()
        backgroundScope.launch { flow.state.collect { seen += it.step } }
        advanceTimeBy(20.seconds)
        runCurrent()
        assertFalse(sent)
        assertEquals<List<ActionStep?>>(listOf(null), seen.distinct())
    }

    /** What the user has read makes room for the next action's sheet; an unknown outcome waits for them, as nobody else says it. */
    @Test
    fun aSeenFailureGoesWhenAnotherActionStartsAndAnUnknownOutcomeStays() = runTest(timeout = 10.seconds) {
        val steps = fakeSteps()
        steps.preparation = { action, _ -> ready(cordon, action) }
        val flow = flowOf(steps)
        val failed = WriteResult.Failed(KubeFailure.Timeout)
        for ((result, stays) in listOf(failed to false, WriteResult.Unknown(UnknownReason.CONNECTION_LOST) to true)) {
            steps.plans += plan(cordon, Friction.UndoSnackbar)
            steps.progress = finished(result)
            flow.start(node, StandardAction.CORDON)
            runCurrent()
            assertTrue(flow.state.value.notice != null, "$result")
            flow.onEvent(ActionEvent.NoticeShown)

            steps.objectState = ObjectState.Ready(detail(web))
            flow.start(web, StandardAction.SCALE)
            runCurrent()
            assertIs<ActionStep.ScaleInput>(flow.state.value.step)
            assertEquals(stays, flow.state.value.notice != null, "$result")
            flow.onEvent(ActionEvent.Cancel)
        }
    }
}
