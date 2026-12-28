package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.descriptor.ComfortAction
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DeclaredCall
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.widget
import io.github.johnnycube.pock8s.ui.action.PackDryRun
import io.github.johnnycube.pock8s.ui.action.PackEvent
import io.github.johnnycube.pock8s.ui.action.PackNotice
import io.github.johnnycube.pock8s.ui.action.PackStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A built-in pack's action on the detail, in the ViewModel, on the domain's real use cases and gate: it is offered only
 * when its permission is allowed, a refusal arrives as its code, the confirmation opens only after the dry run, and a
 * lock after the dry run makes it dry-run again instead of sending.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailPackActionTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()
    private val kind = Fixtures.widgets.groupKind
    private val body = """{"spec":{"suspend":true},"metadata":{"uid":"uid-blue"}}"""
    private val suspendQuery = AccessQuery("patch", "example.com", "widgets", name = "blue")
    private val asked = mutableListOf<Pair<String?, AccessQuery>>()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun request() = ActionRequest(ActionVerb.PATCH, kind, "shop", listOf("blue"), patchType = PatchType.MERGE, body = body)

    /** The pack's descriptor of widgets with Suspend (its `when` holds) and Resume (it does not), on an open lab cluster. */
    private suspend fun rig(plan: DescriptorPlan = DescriptorPlan.Planned(request()), policy: WritePolicy = WritePolicy.OPEN) {
        harness.clusters.save(Fixtures.cluster(id = "lab", writePolicy = policy))
        val patch = DeclaredCall(ActionVerb.PATCH, kind, patchType = PatchType.MERGE)
        val entry = ComfortEntry(
            kind,
            "widget-pack",
            DescriptorOrigin.BUILT_IN,
            "flux pack",
            actions = listOf(ComfortAction("suspend", "Suspend", patch), ComfortAction("resume", "Resume", patch)),
        )
        harness.descriptors.publish(ComfortCatalog(listOf(entry), revision = 1))
        harness.descriptors.objectReadings[kind] = ComfortReading(actionIds = listOf("suspend"))
        harness.descriptors.plans[kind to "suspend"] = plan
        val content = fields("apiVersion" to text("example.com/v1"), "kind" to text("Widget"))
        harness.obj(widget).value = ObjectState.Ready(ObjectDetail(widget, "uid-blue", "1", content = content))
    }

    private fun TestScope.detail(answer: (AccessQuery) -> AccessAnswer = { AccessAnswer.Allowed }): DetailViewModel {
        val viewModel = harness.viewModel(
            widget,
            dispatcher,
            access = DetailAccess { namespace, query ->
                asked += namespace to query
                answer(query)
            },
        )
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    private fun DetailViewModel.start() = onIntent(DetailIntent.Pack(PackEvent.Start("suspend", "Suspend")))

    private fun DetailViewModel.confirm() = (state.value.packAction.step as PackStep.Confirm)

    private fun typed(text: String) = Confirmation.Typed(text)

    @Test
    fun anAllowedActionIsOfferedEnabled() = runTest(dispatcher) {
        rig()
        val allowed = detail()
        assertEquals(PackActionsModel("flux pack", listOf(PackActionModel("suspend", "Suspend"))), allowed.state.value.packActions)
        // Asked as its call goes out: patch on the widget by name, in the object's namespace. Resume's `when` does not hold.
        assertTrue(("shop" to suspendQuery) in asked)
        allowed.onIntent(DetailIntent.Explain(HintedAction.Pack("suspend", "Suspend")))
        assertEquals(null, allowed.state.value.hint, "an action that may run has no hint")
    }

    /**
     * A denied action is offered locked with the permission its call lacks. A tap opens the hint that names it, and
     * starts nothing: no confirmation, no dry run.
     */
    @Test
    fun aDeniedActionIsOfferedDisabledAndATapShowsItsPermissionAndNeverStarts() = runTest(dispatcher) {
        rig()
        val missing = MissingPermission(suspendQuery, "shop")
        val denied = detail { AccessAnswer.Denied(missing) }
        val block = ActionBlock(missing)
        assertEquals(PackActionsModel("flux pack", listOf(PackActionModel("suspend", "Suspend", block))), denied.state.value.packActions)
        assertFalse(denied.state.value.packActions.actions.single().enabled)

        denied.onIntent(DetailIntent.Explain(HintedAction.Pack("suspend", "Suspend")))
        assertEquals(ActionHint(HintedAction.Pack("suspend", "Suspend"), block), denied.state.value.hint)
        // A start sent all the same, as a stale or forged intent would, does nothing either.
        denied.start()
        assertEquals(null, denied.state.value.packAction.step)
        assertTrue(harness.session.writes.dryRuns.isEmpty())
        assertTrue(harness.session.writes.tickets.isEmpty())

        denied.onIntent(DetailIntent.DismissHint)
        assertEquals(null, denied.state.value.hint)
    }

    /** The hint follows what the cluster allows now: granted later, the action is enabled and the card goes for good. */
    @Test
    fun aHintGoesWhenTheActionBecomesAllowed() = runTest(dispatcher) {
        rig()
        val missing = MissingPermission(suspendQuery, "shop")
        var answer: AccessAnswer = AccessAnswer.Denied(missing)
        val viewModel = detail { answer }
        viewModel.onIntent(DetailIntent.Explain(HintedAction.Pack("suspend", "Suspend")))
        assertEquals(ActionHint(HintedAction.Pack("suspend", "Suspend"), ActionBlock(missing)), viewModel.state.value.hint)

        // An admin grants patch; a 403 or a refresh elsewhere forgets the cached answers and the offer is asked again.
        answer = AccessAnswer.Allowed
        harness.session.accessCache.invalidateAll()
        assertTrue(viewModel.state.value.packActions.actions.single().enabled)
        assertEquals(null, viewModel.state.value.hint)

        // Denied again: no card comes back by itself, only a new tap opens one.
        answer = AccessAnswer.Denied(missing)
        harness.session.accessCache.invalidateAll()
        assertFalse(viewModel.state.value.packActions.actions.single().enabled)
        assertEquals(null, viewModel.state.value.hint)
    }

    /** One whose permission the review cannot answer is locked too, and its hint says it could not be checked. */
    @Test
    fun anActionWhosePermissionIsUnknownIsOfferedDisabledAndNeverStarts() = runTest(dispatcher) {
        rig()
        val unknown = detail { AccessAnswer.Unknown }
        assertTrue(("shop" to suspendQuery) in asked, "it was asked")
        val block = ActionBlock(MissingPermission(suspendQuery, "shop"), checked = false)
        assertEquals(PackActionsModel("flux pack", listOf(PackActionModel("suspend", "Suspend", block))), unknown.state.value.packActions)

        unknown.onIntent(DetailIntent.Explain(HintedAction.Pack("suspend", "Suspend")))
        assertEquals(ActionHint(HintedAction.Pack("suspend", "Suspend"), block), unknown.state.value.hint)
        unknown.start()
        assertEquals(null, unknown.state.value.packAction.step)
        assertTrue(harness.session.writes.dryRuns.isEmpty())
    }

    /** Two taps on the button while the send is on its way: one send, one permit, one log row of the write. */
    @Test
    fun aSecondConfirmationWhileSendingDoesNothing() = runTest(dispatcher) {
        rig()
        val viewModel = detail()
        viewModel.start()
        assertEquals(PackDryRun.Accepted, viewModel.confirm().dryRun)
        // The first send is confirmed and holds before `Sending`, where the sheet still shows the confirmation.
        val hold = CompletableDeferred<Unit>()
        harness.packSendHold = hold
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        assertEquals(1, harness.session.writes.tickets.size, "the dry run's only, nothing sent yet")
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        hold.complete(Unit)
        assertEquals(PackNotice.Done(widget, "Suspend", pending = false), viewModel.state.value.packAction.notice)
        assertEquals(1, harness.session.writes.sent.size)
        assertEquals(1, harness.session.writes.tickets.count { !it.dryRun }, "one permit")
        val writes = harness.log.entries.filter { !it.dryRun }
        assertEquals(1, writes.map { it.attempt }.distinct().size, "one attempt: $writes")
        assertTrue(writes.none { it.outcome == ActionOutcome.CANCELLED }, "$writes")
    }

    /**
     * "Dry run again" after the object changed (here: deleted and made again, a new uid) prepares the call anew: the sheet
     * shows the new bytes at once, and they confirm only once their own dry run was accepted.
     */
    @Test
    fun aDryRunAgainShowsTheNewCallAndWaitsForItsDryRun() = runTest(dispatcher) {
        rig()
        val viewModel = detail()
        viewModel.start()
        harness.writeWindow.closeAll()
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        assertEquals(PackDryRun.Stale, viewModel.confirm().dryRun)

        val newBody = """{"spec":{"suspend":true},"metadata":{"uid":"uid-blue-2"}}"""
        val content = fields("apiVersion" to text("example.com/v1"), "kind" to text("Widget"))
        harness.obj(widget).value = ObjectState.Ready(ObjectDetail(widget, "uid-blue-2", "2", content = content))
        harness.descriptors.plans[kind to "suspend"] = DescriptorPlan.Planned(request().copyBody(newBody))
        val answer = CompletableDeferred<Unit>()
        harness.session.writes.onSend = { answer.await() }
        viewModel.onIntent(DetailIntent.Pack(PackEvent.DryRunAgain))
        val waiting = viewModel.confirm()
        assertEquals(newBody, waiting.call.body)
        assertEquals(PackDryRun.Running, waiting.dryRun)
        assertFalse(waiting.confirmable)
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        assertTrue(harness.session.writes.sent.isEmpty())

        answer.complete(Unit)
        assertEquals(PackDryRun.Accepted, viewModel.confirm().dryRun)
        assertEquals(newBody, harness.session.writes.dryRuns.last().body)
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        assertEquals(listOf(newBody), harness.session.writes.sent.map { it.body })
    }

    private fun ActionRequest.copyBody(body: String) =
        ActionRequest(verb, target, namespace, names, patchType = patchType, body = body)

    @Test
    fun aRefusalArrivesAsItsCodeAndNothingGoesOut() = runTest(dispatcher) {
        rig(plan = DescriptorPlan.Refused(PlanRefusal.NOT_THIS_OBJECT))
        val viewModel = detail()
        viewModel.start()
        assertEquals(PackNotice.Refused(widget, "Suspend", PlanRefusal.NOT_THIS_OBJECT), viewModel.state.value.packAction.notice)
        assertEquals(null, viewModel.state.value.packAction.step)
        assertTrue(harness.session.writes.dryRuns.isEmpty() && harness.session.writes.sent.isEmpty())
    }

    /** The sheet shows the prepared call at once; nothing confirms it until the server accepted its dry run. */
    @Test
    fun theConfirmationOpensOnlyAfterTheDryRun() = runTest(dispatcher) {
        rig()
        val answer = CompletableDeferred<Unit>()
        harness.session.writes.onSend = { answer.await() }
        val viewModel = detail()
        viewModel.start()
        val waiting = viewModel.confirm()
        assertEquals(CallPreview.of(request()), waiting.call)
        assertEquals(body, waiting.call.body)
        assertEquals(PackDryRun.Running, waiting.dryRun)
        assertFalse(waiting.confirmable)
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        assertTrue(harness.session.writes.sent.isEmpty(), "nothing goes out before the dry run")

        answer.complete(Unit)
        val open = viewModel.confirm()
        assertEquals(PackDryRun.Accepted, open.dryRun)
        // A patch of a custom kind is T3: the object's name is typed.
        assertEquals("blue", assertIs<Friction.TypedConfirmation>(open.friction).text)
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        assertEquals(PackNotice.Done(widget, "Suspend", pending = false), viewModel.state.value.packAction.notice)
        assertEquals(listOf(body), harness.session.writes.sent.map { it.body })
        assertEquals(harness.session.writes.dryRuns.single(), harness.session.writes.sent.single(), "sent as dry-run")
        val fingerprint = FakeSha256.digest(DetailHarness.PACK_TEXT.encodeToByteArray()).joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
        assertEquals(setOf("flux pack: widget-pack/suspend sha256:$fingerprint"), harness.log.entries.map { it.origin }.toSet())
    }

    /** A dry run that answered no keeps the button closed, with the server's reason. */
    @Test
    fun aRefusedDryRunKeepsItClosed() = runTest(dispatcher) {
        rig()
        harness.session.writes.result =
            { WriteResult.Failed(KubeFailure.Invalid(listOf(InvalidCause("spec.suspend", "FieldValueInvalid", "no")))) }
        val viewModel = detail()
        viewModel.start()
        val refused = viewModel.confirm()
        assertIs<PackDryRun.Refused>(refused.dryRun)
        assertFalse(refused.confirmable)
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        assertTrue(harness.session.writes.sent.isEmpty())
    }

    /** A lock after the dry run: the send is refused with DRY_RUN_AGAIN, said as a stale dry run, and offered again. */
    @Test
    fun aLockAfterTheDryRunAsksForItAgain() = runTest(dispatcher) {
        rig()
        val viewModel = detail()
        viewModel.start()
        assertEquals(PackDryRun.Accepted, viewModel.confirm().dryRun)
        harness.writeWindow.closeAll()
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        val stale = viewModel.confirm()
        assertEquals(PackDryRun.Stale, stale.dryRun)
        assertFalse(stale.confirmable)
        assertTrue(harness.session.writes.sent.isEmpty(), "nothing was sent")

        viewModel.onIntent(DetailIntent.Pack(PackEvent.DryRunAgain))
        assertEquals(PackDryRun.Accepted, viewModel.confirm().dryRun)
        assertEquals(2, harness.session.writes.dryRuns.size)
        viewModel.onIntent(DetailIntent.Pack(PackEvent.Confirmed(typed("blue"))))
        assertEquals(PackNotice.Done(widget, "Suspend", pending = false), viewModel.state.value.packAction.notice)
        assertEquals(1, harness.session.writes.sent.size)
    }

    /** Behind a write window the dry run waits for it; once it opened the call is dry-run and confirmed as usual. */
    @Test
    fun aClusterBehindAWindowOpensItFirst() = runTest(dispatcher) {
        rig(policy = WritePolicy.WRITE_WINDOW)
        val viewModel = detail()
        viewModel.start()
        assertIs<PackStep.ReadOnly>(viewModel.state.value.packAction.step)
        assertTrue(harness.session.writes.dryRuns.isEmpty())
        viewModel.onIntent(DetailIntent.Pack(PackEvent.OpenWindow))
        assertEquals(PackDryRun.Accepted, viewModel.confirm().dryRun)
    }

    /** The last known state of an object that is gone offers no action of its pack, and a late tap starts none. */
    @Test
    fun aDeletedObjectOffersNoPackAction() = runTest(dispatcher) {
        rig()
        val viewModel = detail()
        assertTrue(viewModel.state.value.packActions.actions.isNotEmpty())
        harness.obj(widget).value = ObjectState.Deleted(null)
        assertEquals(PackActionsModel(), viewModel.state.value.packActions)
        viewModel.start()
        assertEquals(null, viewModel.state.value.packAction.step)
    }

    /**
     * A tap that was on its way when the object went: its last known state still reads as one the pack can act on. Nothing is asked of
     * the cluster, so there is no outcome to say either.
     */
    @Test
    fun aLateTapOnADeletedObjectStartsNoPackAction() = runTest(dispatcher) {
        rig()
        val viewModel = detail()
        val last = (harness.obj(widget).value as ObjectState.Ready).detail
        harness.obj(widget).value = ObjectState.Deleted(last)
        viewModel.start()
        assertEquals(null, viewModel.state.value.packAction.step)
        assertEquals(null, viewModel.state.value.packAction.notice)

        harness.obj(widget).value = ObjectState.Ready(last)
        viewModel.start()
        assertIs<PackStep.Confirm>(viewModel.state.value.packAction.step)
    }
}
