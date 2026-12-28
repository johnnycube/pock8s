package io.github.johnnycube.pock8s.ui.action

import io.github.johnnycube.pock8s.domain.descriptor.ComfortAction
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DeclaredCall
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreparedDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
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
 * The steps of a pack's action on screen, on the domain's real use cases ([PackActionUseCases]), with a test's answers
 * in place of a step where it needs one: each refusal, each dry-run answer, the write window, the cancel delay and each
 * outcome.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PackActionFlowTest {
    private val time = TestTime()
    private val cluster = ClusterId("lab")
    private val kind = Fixtures.widgets.groupKind
    private val blue = ObjectRef(kind, "shop", "blue")
    private val body = """{"spec":{"suspend":true},"metadata":{"uid":"uid-blue"}}"""
    private val sessions = FakeClusterSessions()
    private val session = sessions.session(cluster).also { it.discovery.ready(Fixtures.catalog) }
    private val clusters = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab", writePolicy = WritePolicy.OPEN)))
    private val descriptors = FakeDescriptorRuntime()
    private val log = FakeActionLogStore()
    private val verifier = FakeReauthProofVerifier(time)
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    private var windowProof = true
    private val appJob = Job()
    private val scheduler = TestCoroutineScheduler()
    private val writes = ConfirmedWrites(CoroutineScope(StandardTestDispatcher(scheduler) + appJob))

    /** The app's scope runs on the same virtual time as the test's. */
    private fun packTest(timeout: Duration = 10.seconds, body: suspend TestScope.() -> Unit) =
        runTest(StandardTestDispatcher(scheduler), timeout = timeout) {
            try {
                body()
            } finally {
                appJob.cancel()
            }
        }

    private val real = PackActionUseCases(
        PrepareDescriptorAction(
            sessions,
            descriptors,
            time,
            { listOf(DescriptorSource(DescriptorOrigin.BUILT_IN, "flux pack", "the pack's text")) },
            FakeSha256,
        ),
        PreviewDescriptorAction(
            authority.previewWrite(clusters, sessions, log, time, SequentialIds()),
            PlanWrite(clusters, authority.guard, FakeClusterSettingsStore()),
            authority.guard,
        ),
        RunDescriptorAction(authority.writeGate(clusters, sessions, log, time, SequentialIds()), authority.guard),
        RequestWriteWindow(
            clusters,
            { purpose -> if (windowProof) Outcome.Success(verifier.issue(purpose)) else Outcome.Failure(KubeFailure.Timeout) },
            authority.openWriteWindow,
        ),
        ObserveClusters(clusters),
        writes,
    )

    /** The real steps, each replaced where a test sets an answer. */
    private inner class Steps : PackActionSteps by real {
        var preparation: DescriptorActionPreparation? = null
        var preview: DescriptorActionPreview? = null
        var progress: ((DescriptorActionPreview.Ready) -> Flow<WriteProgress>)? = null
        var window: WindowAnswer? = null
        var noProfile = false

        var prepares = 0

        override suspend fun prepare(cluster: ClusterId, ref: ObjectRef, actionId: String): DescriptorActionPreparation {
            prepares++
            return preparation ?: real.prepare(cluster, ref, actionId)
        }

        override suspend fun preview(cluster: ClusterId, action: PreparedDescriptorAction) = preview ?: real.preview(cluster, action)

        override fun run(cluster: ClusterId, preview: DescriptorActionPreview.Ready, confirmation: Confirmation, cancelFor: Duration) =
            progress?.invoke(preview) ?: real.run(cluster, preview, confirmation, cancelFor)

        override suspend fun openWindow(cluster: ClusterId) = window ?: real.openWindow(cluster)

        override suspend fun profile(cluster: ClusterId) = if (noProfile) null else real.profile(cluster)
    }

    private suspend fun rig() {
        val patch = DeclaredCall(ActionVerb.PATCH, kind, patchType = PatchType.MERGE)
        val entry =
            ComfortEntry(
                kind,
                "widget-pack",
                DescriptorOrigin.BUILT_IN,
                "flux pack",
                actions = listOf(ComfortAction("suspend", "Suspend", patch)),
            )
        descriptors.publish(ComfortCatalog(listOf(entry), revision = 1))
        descriptors.objectReadings[kind] = ComfortReading(actionIds = listOf("suspend"))
        val request = ActionRequest(ActionVerb.PATCH, kind, "shop", listOf("blue"), patchType = PatchType.MERGE, body = body)
        descriptors.plans[kind to "suspend"] = DescriptorPlan.Planned(request)
        val content = fields("apiVersion" to text("example.com/v1"), "kind" to text("Widget"))
        session.resources.obj(blue).value = ObjectState.Ready(ObjectDetail(blue, "uid-blue", "1", content = content))
    }

    private suspend fun TestScope.flow(steps: PackActionSteps = Steps()): PackActionFlow {
        rig()
        return PackActionFlow(cluster, blue, steps, backgroundScope, testScheduler.timeSource)
    }

    private fun PackActionFlow.start() = onEvent(PackEvent.Start("suspend", "Suspend"))

    private fun PackActionFlow.confirm() = assertIs<PackStep.Confirm>(state.value.step)

    private val typed = Confirmation.Typed("blue")

    @Test
    fun theRealStepsDryRunThenSendTheCall() = packTest {
        val flow = flow(real)
        flow.start()
        runCurrent()
        val confirm = flow.confirm()
        assertEquals(PackDryRun.Accepted, confirm.dryRun)
        assertEquals(body, confirm.call.body)
        assertEquals("homelab", confirm.target?.clusterName)
        assertIs<Friction.TypedConfirmation>(confirm.friction)
        flow.onEvent(PackEvent.Confirmed(typed))
        runCurrent()
        assertEquals(PackNotice.Done(blue, "Suspend", pending = false), flow.state.value.notice)
        assertEquals(listOf(body), session.writes.sent.map { it.body })
        // A new start clears a success's notice, but none that was not on screen yet, as while another sheet was open.
        flow.start()
        runCurrent()
        assertIs<PackNotice.Done>(flow.state.value.notice)
        flow.onEvent(PackEvent.Cancel)
        flow.onEvent(PackEvent.NoticeShown)
        flow.start()
        runCurrent()
        assertNull(flow.state.value.notice)
        flow.onEvent(PackEvent.Cancel)
        assertNull(flow.state.value.step)
    }

    @Test
    fun eachRefusalBeforeTheDryRunIsANotice() = packTest {
        val steps = Steps()
        val flow = flow(steps)
        steps.preparation = DescriptorActionPreparation.Refused(PlanRefusal.NOT_OFFERED)
        flow.start()
        runCurrent()
        assertEquals(PackNotice.Refused(blue, "Suspend", PlanRefusal.NOT_OFFERED), flow.state.value.notice)
        steps.preparation = DescriptorActionPreparation.Gone
        flow.start()
        runCurrent()
        assertEquals(PackNotice.Gone(blue, "Suspend"), flow.state.value.notice)
        steps.preparation = DescriptorActionPreparation.Failed(KubeFailure.Timeout)
        flow.start()
        runCurrent()
        assertEquals(PackNotice.Failed(blue, "Suspend", KubeFailure.Timeout), flow.state.value.notice)
        flow.onEvent(PackEvent.DismissNotice)
        assertNull(flow.state.value.notice)
        assertTrue(session.writes.dryRuns.isEmpty())
    }

    @Test
    fun eachDryRunAnswerKeepsTheButtonClosedButTheAccepted() = packTest {
        val steps = Steps()
        val flow = flow(steps)
        steps.preview =
            DescriptorActionPreview.Refused(KubeFailure.Forbidden(AccessQuery("patch", "example.com", "widgets", name = "blue"), "shop"))
        flow.start()
        runCurrent()
        assertIs<PackDryRun.Refused>(flow.confirm().dryRun)
        steps.preview = DescriptorActionPreview.Refused(KubeFailure.Timeout)
        flow.start()
        runCurrent()
        assertEquals(PackDryRun.Unanswered, flow.confirm().dryRun)
        steps.preview = DescriptorActionPreview.Rejected("No.")
        flow.start()
        runCurrent()
        assertEquals(PackDryRun.Stopped("No."), flow.confirm().dryRun)
        // A confirmation before the dry run was accepted does nothing.
        flow.onEvent(PackEvent.Confirmed(typed))
        runCurrent()
        assertTrue(session.writes.sent.isEmpty())
        // A stopped dry run is not offered again; an unanswered one is, and keeps the sheet up while it runs.
        flow.onEvent(PackEvent.DryRunAgain)
        assertEquals(PackDryRun.Stopped("No."), flow.confirm().dryRun)
        steps.preview = DescriptorActionPreview.Refused(KubeFailure.Timeout)
        flow.start()
        runCurrent()
        steps.preview = null
        flow.onEvent(PackEvent.DryRunAgain)
        runCurrent()
        assertEquals(PackDryRun.Accepted, flow.confirm().dryRun)
    }

    @Test
    fun aWindowIsOpenedFirstAndItsAnswersAreKept() = packTest {
        val steps = Steps()
        val flow = flow(steps)
        steps.preview = DescriptorActionPreview.RequiresWriteWindow
        flow.start()
        runCurrent()
        assertIs<PackStep.ReadOnly>(flow.state.value.step)
        steps.window = WindowAnswer.CANCELLED
        flow.onEvent(PackEvent.OpenWindow)
        runCurrent()
        assertIs<PackStep.ReadOnly>(flow.state.value.step)
        steps.window = WindowAnswer.NOT_OPENED
        flow.onEvent(PackEvent.OpenWindow)
        runCurrent()
        assertEquals(PackNotice.NotSent(blue, "Suspend", NotSentReason.WINDOW_NOT_OPENED), flow.state.value.notice)

        flow.start()
        runCurrent()
        steps.window = null
        steps.preview = null
        val before = steps.prepares
        flow.onEvent(PackEvent.OpenWindow)
        runCurrent()
        assertEquals(PackDryRun.Accepted, flow.confirm().dryRun)
        // Prepared again from the object as it is now, as "Dry run again" does.
        assertEquals(before + 1, steps.prepares)
    }

    @Test
    fun withoutTheClustersProfileAWindowCannotBeAsked() = packTest {
        val steps = Steps().apply {
            noProfile = true
            preview = DescriptorActionPreview.RequiresWriteWindow
        }
        val flow = flow(steps)
        flow.start()
        runCurrent()
        assertEquals(PackNotice.NotSent(blue, "Suspend", NotSentReason.WINDOW_NOT_OPENED), flow.state.value.notice)
    }

    @Test
    fun theCancelDelayCountsDownAndEachOutcomeIsSaid() = packTest {
        val steps = Steps()
        val flow = flow(steps)
        val outcomes = listOf(
            WriteResult.Failed(KubeFailure.Timeout) to PackNotice.Failed(blue, "Suspend", KubeFailure.Timeout),
            WriteResult.Lapsed to PackNotice.NotSent(blue, "Suspend", NotSentReason.LAPSED),
            WriteResult.LapsedAfterAttempt to PackNotice.NotSent(blue, "Suspend", NotSentReason.LAPSED_AFTER_ATTEMPT),
            WriteResult.ServerChanged to PackNotice.NotSent(blue, "Suspend", NotSentReason.SERVER_CHANGED),
            WriteResult.TicketRefused to PackNotice.NotSent(blue, "Suspend", NotSentReason.REFUSED),
        )
        steps.progress = {
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T3_DESTRUCTIVE_WIDE, 5.seconds))
                delay(5.seconds)
                emit(WriteProgress.Sending)
                emit(WriteProgress.Finished(WriteResult.Unknown(UnknownReason.NO_ANSWER)))
            }
        }
        flow.start()
        runCurrent()
        flow.onEvent(PackEvent.Confirmed(typed))
        runCurrent()
        assertEquals(5.seconds, assertIs<PackStep.Counting>(flow.state.value.step).total)
        advanceTimeBy(6.seconds)
        runCurrent()
        assertIs<PackNotice.Unknown>(flow.state.value.notice)
        flow.onEvent(PackEvent.DismissNotice)
        for ((result, notice) in outcomes) {
            steps.progress = { flow { emit(WriteProgress.Finished(result)) } }
            flow.start()
            runCurrent()
            flow.onEvent(PackEvent.Confirmed(typed))
            runCurrent()
            assertEquals(notice, flow.state.value.notice)
            flow.onEvent(PackEvent.DismissNotice)
        }
    }

    /** A pack's confirmed action goes on without its screen, warns of a second run, and ends in the shell. */
    @Test
    fun aConfirmedCallOutlivesItsScreenAndEndsInTheShell() = packTest {
        val steps = Steps()
        val answer = CompletableDeferred<WriteResult>()
        steps.progress = {
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T3_DESTRUCTIVE_WIDE, 5.seconds))
                delay(5.seconds)
                emit(WriteProgress.Sending)
                emit(WriteProgress.Finished(answer.await()))
            }
        }
        rig()
        val screen = Job(backgroundScope.coroutineContext[Job])
        val flow = PackActionFlow(cluster, blue, steps, CoroutineScope(backgroundScope.coroutineContext + screen), testScheduler.timeSource)
        flow.start()
        runCurrent()
        flow.onEvent(PackEvent.Confirmed(typed))
        runCurrent()
        screen.cancel()
        runCurrent()
        suspend fun home() = writes.left.first().map { assertIs<LeftWrites.Pack>(it) }
        assertIs<PackStep.Counting>(home().single().state.step)
        val early = flow(steps)
        early.start()
        runCurrent()
        assertEquals(PackStep.StillOut(blue, "Suspend", "suspend", sent = false), early.state.value.step)
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(PackStep.StillOut(blue, "Suspend", "suspend", sent = true), early.state.value.step)
        assertEquals(listOf(SendingPackAction(blue, "Suspend", sent = true)), home().single().state.sending)

        val other = flow(steps)
        other.start()
        runCurrent()
        assertEquals(PackStep.StillOut(blue, "Suspend", "suspend", sent = true), other.state.value.step)
        other.onEvent(PackEvent.StartAgain)
        runCurrent()
        assertEquals(PackDryRun.Accepted, other.confirm().dryRun)

        answer.complete(WriteResult.Unknown(UnknownReason.NO_ANSWER))
        runCurrent()
        val left = home().single()
        assertIs<PackNotice.Unknown>(left.state.notice)
        writes.onEvent(LeftWriteEvent.Pack(left.id, PackEvent.DismissNotice))
        assertTrue(home().isEmpty())
    }

    /** A pack's call that is out of sight is the shell's to show, and it is said to be sent only when it is. */
    @Test
    fun aHiddenScreensCallIsShownAndNotSaidToBeSentBeforeItWas() = packTest {
        val steps = Steps()
        val session = CompletableDeferred<Unit>()
        steps.progress = {
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T2_DESTRUCTIVE_SMALL, Duration.ZERO))
                session.await()
                emit(WriteProgress.Sending)
                emit(WriteProgress.Finished(WriteResult.Unknown(UnknownReason.NO_ANSWER)))
            }
        }
        val flow = flow(steps)
        flow.start()
        runCurrent()
        flow.onEvent(PackEvent.Confirmed(typed))
        flow.onScreen(false)
        runCurrent()
        suspend fun left() = writes.left.first().map { assertIs<LeftWrites.Pack>(it).state }
        assertEquals(listOf(SendingPackAction(blue, "Suspend", sent = false)), left().single().sending)
        session.complete(Unit)
        runCurrent()
        assertIs<PackNotice.Unknown>(left().single().notice)
        flow.onScreen(true)
        assertTrue(left().isEmpty())
        assertIs<PackNotice.Unknown>(flow.state.value.notice)
    }

    @Test
    fun anotherActionInPlaceOfACountdownSaysSo() = packTest {
        val steps = Steps()
        var sent = false
        steps.progress = {
            flow {
                emit(WriteProgress.Confirmed(RiskTier.T3_DESTRUCTIVE_WIDE, 5.seconds))
                delay(5.seconds)
                sent = true
                emit(WriteProgress.Sending)
            }
        }
        val flow = flow(steps)
        flow.start()
        runCurrent()
        flow.onEvent(PackEvent.Confirmed(typed))
        runCurrent()
        flow.start()
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(PackNotice.NotSent(blue, "Suspend", NotSentReason.REPLACED), flow.state.value.notice)
        assertEquals(PackDryRun.Accepted, flow.confirm().dryRun)
        assertTrue(!sent)
    }

    @Test
    fun theGateSaysNoOrAsksForTheDryRunAgain() = packTest {
        val steps = Steps()
        val flow = flow(steps)
        val answers = listOf(
            WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN) to null,
            WriteProgress.RequiresWriteWindow to null,
            WriteProgress.Rejected("Not now.") to PackNotice.NotSent(blue, "Suspend", NotSentReason.REFUSED),
        )
        for ((answer, notice) in answers) {
            steps.progress = { flow { emit(answer) } }
            flow.start()
            runCurrent()
            flow.onEvent(PackEvent.Confirmed(typed))
            runCurrent()
            if (notice == null) {
                assertEquals(PackDryRun.Stale, flow.confirm().dryRun)
            } else {
                assertEquals(notice, flow.state.value.notice)
            }
        }
    }
}
