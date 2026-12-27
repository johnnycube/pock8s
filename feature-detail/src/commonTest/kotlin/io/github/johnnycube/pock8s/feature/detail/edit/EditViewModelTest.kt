package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.edit.ChangeOrigin
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.edit.MergeSide
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The edit screen's steps over the domain's use cases and a fake cluster: each step and each failure. */
class EditViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private val navigator = RecordingNavigator()
    private val editors = TextEditor.Companion.Factory()

    @AfterTest
    fun stop() = scope.cancel()

    private fun viewModel(server: EditCluster, savedState: SavedStateHandle = SavedStateHandle()): EditViewModel =
        useCases(server.rig).viewModel(EditArgs(server.cluster, server.ref), navigator, savedState, editors, dispatcher, scope)

    private val EditViewModel.step: EditStep get() = state.value.step
    private val draft: TextEditor get() = editors.last!!

    private fun EditViewModel.review(): EditStep.Review {
        onIntent(EditIntent.Review)
        return assertIs<EditStep.Review>(step)
    }

    @Test
    fun theObjectOpensAndTheDraftNeverReachesSavedState() = runTest(dispatcher) {
        val server = EditCluster()
        val saved = SavedStateHandle()
        val vm = viewModel(server, saved)
        assertIs<EditStep.Editing>(vm.step)
        assertEquals(server.base.text, vm.editor!!.text)
        assertEquals("LAB", vm.state.value.target?.clusterCode)
        assertEquals(listOf("web"), vm.state.value.target?.names)
        draft.replace("replicas: 2", "replicas: 3")
        assertTrue(vm.state.value.dirty)
        vm.review()
        vm.onIntent(EditIntent.ShowDiff(DiffView.UNIFIED))
        // Only that an edit was open, and how the diff is drawn: no text, no diff, no value.
        assertEquals(setOf("edit.opened", "edit.diffView"), saved.keys())
        assertTrue(saved.keys().none { key -> saved.get<Any>(key).toString().contains("replicas") })
    }

    @Test
    fun aChangeIsReviewedWithTheServersDiffWarningsAndReceiptAndSaved() = runTest(dispatcher) {
        val server = EditCluster()
        server.warnings = listOf("spec.template: ‮deprecated")
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        val review = vm.review()
        val preview = review.preview
        assertEquals(
            listOf("spec.replicas", "spec.template.spec.containers[web].imagePullPolicy"),
            preview.diff.entries.map {
                it.path.text
            },
        )
        assertEquals(listOf(ChangeOrigin.YOURS, ChangeOrigin.SERVER), preview.diff.entries.map { it.origin })
        assertEquals(server.warnings, preview.warnings)
        assertTrue(preview.receipt.issuedBy(server.rig.authority.guard))
        assertEquals(Friction.DiffConfirm(holdToConfirm = false), preview.friction)
        // The line diff of the same answer: the one line the user changed, and the line the server adds.
        assertEquals(listOf("  replicas: 2"), review.diff.lines.filterIsInstance<DiffLine.Removed>().map { it.text })
        assertEquals(
            listOf("  replicas: 3", "        imagePullPolicy: IfNotPresent"),
            review.diff.lines.filterIsInstance<DiffLine.Added>().map { it.text },
        )
        assertTrue(server.writes.sent.isEmpty(), "a dry run only")

        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(preview.receipt)))
        assertEquals(EditStep.Saved(differences = 0, pending = false), vm.step)
        assertEquals(1, server.writes.sent.size)
        assertEquals(EditCluster.Server(8, 3, "nginx:1.25"), server.server)
        assertFalse(vm.state.value.dirty)
    }

    @Test
    fun aWebhookThatChangedTheObjectSinceTheDryRunIsCounted() = runTest(dispatcher) {
        val server = EditCluster()
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        server.defaulted = false
        val review = vm.review()
        server.defaulted = true
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertEquals(EditStep.Saved(differences = 1, pending = false), vm.step)
    }

    @Test
    fun editingAfterTheDryRunDropsTheDiffAndItsReceipt() = runTest(dispatcher) {
        val server = EditCluster()
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        val review = vm.review()
        draft.replace("replicas: 3", "replicas: 4")
        assertIs<EditStep.Editing>(vm.step)
        // A confirmation of the old diff, should one still arrive, is not taken.
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertTrue(server.writes.sent.isEmpty())
    }

    @Test
    fun anUnchangedDraftHasNothingToSave() = runTest(dispatcher) {
        val vm = viewModel(EditCluster())
        vm.onIntent(EditIntent.Review)
        assertIs<EditStep.Editing>(vm.step)
        assertEquals(EditMessage.UNCHANGED, vm.state.value.message)
    }

    @Test
    fun aLocalProblemIsMarkedAtItsLine() = runTest(dispatcher) {
        val server = EditCluster()
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: two")
        vm.onIntent(EditIntent.Review)
        val editing = assertIs<EditStep.Editing>(vm.step)
        assertEquals(listOf(EditProblem(EditProblem.Kind.SYNTAX, 9, 13)), editing.problems)
        assertEquals(listOf(YamlDiagnostic(9, 13, blocking = true)), draft.diagnostics)
        assertTrue(server.writes.dryRuns.isEmpty(), "no dry run of a text that does not parse")
    }

    /** Regression: the gutter kept the line red after the list of problems was gone. */
    @Test
    fun theMarksGoWithTheProblemsTheyBelongTo() = runTest(dispatcher) {
        val server = EditCluster()
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: two")
        vm.onIntent(EditIntent.Review)
        assertEquals(1, draft.diagnostics.size)
        draft.replace("replicas: two", "replicas: 2")
        vm.onIntent(EditIntent.Review)
        assertEquals(EditMessage.UNCHANGED, vm.state.value.message)
        assertEquals(emptyList(), draft.diagnostics)

        draft.replace("replicas: 2", "replicas: two")
        vm.onIntent(EditIntent.Review)
        assertEquals(1, draft.diagnostics.size)
        draft.replace("replicas: two", "replicas: 3")
        server.writes.onSend = { awaitCancellation() }
        vm.onIntent(EditIntent.Review)
        assertEquals(EditStep.Checking, vm.step)
        draft.replace("replicas: 3", "replicas: 4")
        assertEquals(EditStep.Editing(fromField = true), vm.step)
        assertEquals(emptyList(), draft.diagnostics, "a check that typing ended")
    }

    @Test
    fun theSchemasHintsDoNotStopTheDryRun() = runTest(dispatcher) {
        val vm = viewModel(EditCluster())
        draft.replace("  replicas: 2", "  replicas: 3\n  colour: red")
        val review = vm.review()
        assertEquals(listOf(EditProblem(EditProblem.Kind.UNKNOWN_FIELD, 9, 3)), review.hints)
        assertEquals(listOf(YamlDiagnostic(9, 3, blocking = false)), draft.diagnostics)
    }

    /** A 422 names fields; each message stands next to its line where the field is found, as untrusted text. */
    @Test
    fun theServersCausesStandAtTheirLines() = runTest(dispatcher) {
        val server = EditCluster()
        server.dryRunFailure = KubeFailure.Invalid(
            listOf(
                InvalidCause("spec.template.spec.containers[0].image", "FieldValueInvalid", "must not be empty"),
                InvalidCause(null, null, "the object is invalid"),
            ),
        )
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.onIntent(EditIntent.Review)
        val editing = assertIs<EditStep.Editing>(vm.step)
        assertEquals(listOf(14, null), editing.causes.map { it.line })
        assertEquals(listOf(YamlDiagnostic(14)), draft.diagnostics)
    }

    /** A field-manager conflict lists the owners and offers no force; one without names says so. */
    @Test
    fun otherManagersAreListedAndNeverForced() = runTest(dispatcher) {
        val server = EditCluster()
        val owners = listOf(FieldManagerConflict(".spec.replicas", "hpa-controller", "Update"))
        server.dryRunFailure = KubeFailure.Conflict(ConflictReason.FieldManagers(owners))
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.onIntent(EditIntent.Review)
        assertEquals(EditStep.Editing(owners = owners), vm.step)

        server.dryRunFailure = KubeFailure.Conflict(ConflictReason.Unlisted)
        vm.onIntent(EditIntent.Review)
        assertEquals(EditStep.Editing(ownersUnlisted = true), vm.step)
        assertTrue(server.writes.sent.isEmpty())
    }

    /**
     * A 422 that names no field is refused in words, never a silent return to the editor: the screen showed nothing for
     * it before, so a tap on Review seemed to do nothing.
     */
    @Test
    fun anInvalidAnswerWithoutCausesIsARefusalInWords() = runTest(dispatcher) {
        val server = EditCluster()
        server.dryRunFailure = KubeFailure.Invalid(emptyList())
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.onIntent(EditIntent.Review)
        assertEquals(EditStep.Editing(refusal = KubeFailure.Invalid(emptyList())), vm.step)

        server.dryRunFailure = null
        server.saveResult = WriteResult.Failed(KubeFailure.Invalid(emptyList()))
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(vm.review().preview.receipt)))
        assertEquals(EditStep.Editing(refusal = KubeFailure.Invalid(emptyList()), atSave = true), vm.step)
    }

    /**
     * A webhook's or a policy's refusal is one refusal with its words and its causes, whatever its code: a 409 opens no
     * conflict view and lists no owners, a 403 is no missing permission, a 422 keeps the webhook's name.
     */
    @Test
    fun anAdmissionRefusalIsOneRefusalWhateverItsCode() = runTest(dispatcher) {
        val message = "admission webhook \"guard.example.com\" denied the request: replicas above 2"
        val causes = listOf(InvalidCause("spec.replicas", "FieldManagerConflict", "owned by \"guard\""))
        for (code in listOf(403, 409, 422)) {
            val server = EditCluster()
            val denied = KubeFailure.AdmissionDenied(code, message, causes, byWebhookOrPolicy = true)
            server.dryRunFailure = denied
            val vm = viewModel(server)
            draft.replace("replicas: 2", "replicas: 3")
            vm.onIntent(EditIntent.Review)
            val editing = assertIs<EditStep.Editing>(vm.step, "$code")
            assertEquals(denied, editing.refusal)
            assertEquals(listOf(9), editing.causes.map { it.line }, "$code: its cause at its line")
            assertEquals(emptyList(), editing.owners)
            assertFalse(editing.ownersUnlisted)

            server.dryRunFailure = null
            server.saveResult = WriteResult.Failed(denied)
            vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(vm.review().preview.receipt)))
            val atSave = assertIs<EditStep.Editing>(vm.step, "$code at the save")
            assertEquals(denied to true, atSave.refusal to atSave.atSave)
            assertEquals(1, server.writes.sent.size, "$code: no conflict read, no rebase, nothing sent again")
        }
    }

    @Test
    fun anUnansweredDryRunCannotBeConfirmed() = runTest(dispatcher) {
        val server = EditCluster()
        server.dryRunFailure = KubeFailure.Timeout
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.onIntent(EditIntent.Review)
        assertEquals(EditStep.Editing(refusal = KubeFailure.Timeout), vm.step)
    }

    /** Production: the dry run needs the window; after the proof it runs, and the draft was never touched. */
    @Test
    fun onProductionTheDryRunWaitsForTheWindow() = runTest(dispatcher) {
        val rig = EditRig()
        val server = EditCluster(rig, rig.prod.profile.id)
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.onIntent(EditIntent.Review)
        assertEquals(EditStep.NeedsWindow, vm.step)
        assertTrue(server.writes.dryRuns.isEmpty())

        rig.reauth = { Outcome.Failure(KubeFailure.AuthenticationCancelled) }
        vm.onIntent(EditIntent.OpenWindow)
        assertEquals(EditStep.NeedsWindow, vm.step)

        rig.reauth = { purpose -> Outcome.Success(rig.verifier.issue(purpose)) }
        vm.onIntent(EditIntent.OpenWindow)
        val review = assertIs<EditStep.Review>(vm.step)
        assertEquals(Friction.DiffConfirm(holdToConfirm = true), review.preview.friction)
        assertTrue(draft.text.contains("replicas: 3"))
    }

    /** The app locks while the window's prompt shows: the prompt closes with it, and nothing runs after the unlock. */
    @Test
    fun aLockWhileTheWindowsPromptShowsClosesIt() = runTest(dispatcher) {
        val rig = EditRig()
        val server = EditCluster(rig, rig.prod.profile.id)
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.onIntent(EditIntent.Review)
        var showing = false
        var closed = false
        rig.reauth = {
            showing = true
            try {
                awaitCancellation()
            } finally {
                closed = true
            }
        }
        vm.onIntent(EditIntent.OpenWindow)
        assertTrue(showing)
        rig.authority.lockApp()
        assertTrue(closed, "the prompt closed at the lock")
        assertEquals(EditStep.NeedsWindow, vm.step)
        assertFalse(rig.authority.window.isOpen(rig.prod.profile.id))
        assertTrue(server.writes.dryRuns.isEmpty())
    }

    /** The window closes between the diff and the confirmation: reopened, the same receipt still confirms (3.12). */
    @Test
    fun aWindowThatClosedBeforeTheConfirmationOpensAgainForTheSameDiff() = runTest(dispatcher) {
        val rig = EditRig()
        val server = EditCluster(rig, rig.prod.profile.id)
        rig.openWindow(rig.prod.profile.id)
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        val review = vm.review()
        rig.authority.window.close(rig.prod.profile.id)
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt, held = true)))
        val closed = assertIs<EditStep.Review>(vm.step)
        assertTrue(closed.windowClosed)
        assertEquals(EditMessage.WINDOW_CLOSED, vm.state.value.message)
        assertTrue(server.writes.sent.isEmpty())

        vm.onIntent(EditIntent.OpenWindow)
        val again = assertIs<EditStep.Review>(vm.step)
        assertFalse(again.windowClosed)
        assertEquals(1, server.writes.dryRuns.size, "no new dry run")
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(again.preview.receipt, held = true)))
        assertIs<EditStep.Saved>(vm.step)
    }

    /** A lock closes the window too and takes the dry run with it; what the message says then is in EditAccessibilityTest. */
    @Test
    fun aWindowThatALockClosedOpensAgainForANewReviewOnly() = runTest(dispatcher) {
        val rig = EditRig()
        val server = EditCluster(rig, rig.prod.profile.id)
        rig.openWindow(rig.prod.profile.id)
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        val review = vm.review()
        // What the app's lock and a trip to the background both do.
        rig.authority.window.closeAll()
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt, held = true)))
        assertEquals(EditMessage.WINDOW_CLOSED, vm.state.value.message)
        vm.onIntent(EditIntent.OpenWindow)
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt, held = true)))
        assertEquals(EditMessage.DRY_RUN_AGAIN, vm.state.value.message)
        assertTrue(server.writes.sent.isEmpty())
    }

    @Test
    fun aReceiptOlderThanTenMinutesAsksForANewDryRun() = runTest(dispatcher) {
        val server = EditCluster()
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        val review = vm.review()
        server.rig.time.advanceBy(11.minutes)
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertIs<EditStep.Editing>(vm.step)
        assertEquals(EditMessage.DRY_RUN_AGAIN, vm.state.value.message)
        assertTrue(server.writes.sent.isEmpty())
        assertTrue(draft.text.contains("replicas: 3"), "the draft is kept")
    }

    @Test
    fun eachOutcomeOfTheSaveIsShownAndNoneIsSentAgain() = runTest(dispatcher) {
        val cases = listOf(
            WriteResult.Lapsed to { vm: EditViewModel ->
                assertIs<EditStep.Review>(vm.step)
                assertEquals(EditMessage.LAPSED, vm.state.value.message)
            },
            WriteResult.LapsedAfterAttempt to { vm: EditViewModel ->
                assertIs<EditStep.Review>(vm.step)
                assertEquals(EditMessage.LAPSED_AFTER_ATTEMPT, vm.state.value.message)
            },
            WriteResult.TicketRefused to { vm ->
                assertIs<EditStep.Review>(vm.step)
                assertEquals(EditMessage.NOT_SENT_MISMATCH, vm.state.value.message)
            },
            WriteResult.ServerChanged to { vm ->
                assertIs<EditStep.Editing>(vm.step)
                assertEquals(EditMessage.SERVER_CHANGED, vm.state.value.message)
            },
            WriteResult.Unknown(UnknownReason.NO_ANSWER) to { vm -> assertEquals(EditStep.Unknown, vm.step) },
            WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Unlisted)) to { vm ->
                assertEquals(EditStep.Editing(ownersUnlisted = true, atSave = true), vm.step)
            },
            // A refused save is worded apart from a refused dry run.
            WriteResult.Failed(KubeFailure.Forbidden(AccessQuery("update", "apps", "deployments"), "shop")) to
                { vm -> assertTrue(assertIs<EditStep.Editing>(vm.step).atSave) },
        )
        for ((result, check) in cases) {
            val server = EditCluster()
            server.saveResult = result
            val vm = viewModel(server)
            draft.replace("replicas: 2", "replicas: 3")
            val review = vm.review()
            vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
            check(vm)
            assertEquals(1, server.writes.sent.size, "$result: sent once, never again by itself")
            assertTrue(draft.text.contains("replicas: 3"), "$result: the draft is kept")
        }
    }

    @Test
    fun anUnknownOutcomeLeadsBackToTheObject() = runTest(dispatcher) {
        val server = EditCluster()
        server.saveResult = WriteResult.Unknown(UnknownReason.NO_ANSWER)
        navigator.drill(Route.Detail(server.cluster, server.ref))
        navigator.drill(Route.Edit(server.cluster, server.ref))
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(vm.review().preview.receipt)))
        vm.onIntent(EditIntent.CheckObject)
        assertEquals(Route.Detail(server.cluster, server.ref), navigator.stack.value.top)
    }

    /** Someone changed the object since it was opened: the conflict view, then a rebase, a new dry run and the save. */
    @Test
    fun aStaleSaveOpensTheConflictViewAndTheRebaseNeedsANewDryRun() = runTest(dispatcher) {
        val server = EditCluster()
        val vm = viewModel(server)
        draft.replace("image: nginx:1.25", "image: nginx:1.27")
        val review = vm.review()
        server.change(replicas = 5)
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))

        val conflict = assertIs<EditStep.Conflict>(vm.step)
        assertEquals(listOf("spec.replicas"), conflict.conflict.theirChanges.map { it.path.text })
        assertEquals(listOf(true), conflict.conflict.myChanges.map { it.clean })
        assertTrue(conflict.conflict.overlaps.isEmpty())

        vm.onIntent(EditIntent.Rebase)
        assertIs<EditStep.Editing>(vm.step)
        assertEquals(EditMessage.REBASED, vm.state.value.message)
        assertEquals(EditCluster.text(8, 5, "nginx:1.27"), draft.text)

        val again = vm.review()
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, again.preview.tier)
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(again.preview.receipt)))
        assertIs<EditStep.Saved>(vm.step)
        assertEquals(EditCluster.Server(9, 5, "nginx:1.27"), server.server)
    }

    /** Both changed the same value: the choice is the user's, theirs by default; keeping mine everywhere is T3. */
    @Test
    fun anOverwriteNeedsTheTypedName() = runTest(dispatcher) {
        val server = EditCluster()
        val vm = viewModel(server)
        draft.replace("image: nginx:1.25", "image: nginx:1.27")
        val review = vm.review()
        server.change(image = "nginx:1.26")
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        val conflict = assertIs<EditStep.Conflict>(vm.step)
        val overlap = conflict.conflict.overlaps.single()
        assertEquals(mapOf(overlap.path to MergeSide.THEIRS), conflict.choices)
        vm.onIntent(EditIntent.Choose(overlap.path, MergeSide.MINE))
        assertEquals(mapOf(overlap.path to MergeSide.MINE), assertIs<EditStep.Conflict>(vm.step).choices)

        vm.onIntent(EditIntent.Overwrite)
        assertEquals(EditMessage.REBASED_MINE, vm.state.value.message)
        assertEquals(EditCluster.text(8, 2, "nginx:1.27"), draft.text)
        val again = vm.review()
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, again.preview.tier)
        val typed = assertIs<Friction.TypedConfirmation>(again.preview.friction)
        assertEquals("web", typed.text)

        // The guard takes only the name with this preview's receipt.
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(again.preview.receipt)))
        assertTrue(server.writes.sent.size == 1, "the stale save only")
        vm.review().let { vm.onIntent(EditIntent.Confirm(Confirmation.Typed("web", it.preview.receipt))) }
        assertIs<EditStep.Saved>(vm.step)
        assertEquals(EditCluster.Server(9, 2, "nginx:1.27"), server.server)
    }

    @Test
    fun cancellingTheConflictKeepsTheDraft() = runTest(dispatcher) {
        val server = EditCluster()
        val vm = viewModel(server)
        draft.replace("image: nginx:1.25", "image: nginx:1.27")
        val review = vm.review()
        server.change(replicas = 5)
        vm.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        vm.onIntent(EditIntent.CancelConflict)
        assertIs<EditStep.Editing>(vm.step)
        assertTrue(draft.text.contains("nginx:1.27"))
    }

    /** After the process died the route comes back without the draft: the screen says so and opens the object again. */
    @Test
    fun aRestoredRouteSaysTheDraftIsGone() = runTest(dispatcher) {
        val server = EditCluster()
        val saved = SavedStateHandle()
        viewModel(server, saved).also { draft.replace("replicas: 2", "replicas: 3") }.onIntent(EditIntent.ShowDiff(DiffView.SIDE_BY_SIDE))

        val restored = viewModel(server, saved)
        assertEquals(EditStep.DraftGone, restored.step)
        assertNull(restored.editor)
        assertEquals(DiffView.SIDE_BY_SIDE, restored.state.value.diffView)
        restored.onIntent(EditIntent.OpenCurrent)
        assertIs<EditStep.Editing>(restored.step)
        assertEquals(server.base.text, restored.editor!!.text)
    }

    @Test
    fun leavingAChangedDraftAsksFirst() = runTest(dispatcher) {
        val server = EditCluster()
        navigator.drill(Route.Detail(server.cluster, server.ref))
        navigator.drill(Route.Edit(server.cluster, server.ref))
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.onIntent(EditIntent.Leave)
        assertTrue(vm.state.value.confirmingDiscard)
        vm.onIntent(EditIntent.KeepEditing)
        assertFalse(vm.state.value.confirmingDiscard)
        assertIs<Route.Edit>(navigator.stack.value.top)
        vm.onIntent(EditIntent.Leave)
        vm.onIntent(EditIntent.Discard)
        assertIs<Route.Detail>(navigator.stack.value.top)
    }

    /** A discarded draft is dropped, not only left: nothing of it, not even an undo step, is there to show again. */
    @Test
    fun aDiscardedDraftIsDroppedWithItsUndo() = runTest(dispatcher) {
        val server = EditCluster()
        navigator.drill(Route.Detail(server.cluster, server.ref))
        navigator.drill(Route.Edit(server.cluster, server.ref))
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.review()
        vm.onIntent(EditIntent.BackToEditor)
        vm.onIntent(EditIntent.Leave)
        vm.onIntent(EditIntent.Discard)
        assertIs<Route.Detail>(navigator.stack.value.top)
        assertEquals(server.base.text, draft.text)
        assertFalse(draft.canUndo)
        assertFalse(vm.state.value.dirty)
        assertIs<EditStep.Editing>(vm.step)
    }

    /** Back from the diff and from the conflict view goes to the draft, not away from it. */
    @Test
    fun backFromTheReviewOrTheConflictReturnsToTheDraft() = runTest(dispatcher) {
        val server = EditCluster()
        navigator.drill(Route.Detail(server.cluster, server.ref))
        navigator.drill(Route.Edit(server.cluster, server.ref))
        val vm = viewModel(server)
        draft.replace("replicas: 2", "replicas: 3")
        vm.review()
        vm.onIntent(EditIntent.Leave)
        assertIs<EditStep.Editing>(vm.step)
        assertFalse(vm.state.value.confirmingDiscard)
        assertIs<Route.Edit>(navigator.stack.value.top)
        assertTrue(draft.text.contains("replicas: 3"))
    }

    /** Each reason the guard gives for not sending a confirmed save has its own message; none says only "refused". */
    @Test
    fun eachReasonForNotSendingHasItsOwnMessage() {
        val messages = Redemption.Reason.entries.associateWith { notSentMessage(it) }
        assertEquals(EditMessage.WINDOW_CLOSED, messages.getValue(Redemption.Reason.WINDOW_CLOSED))
        assertEquals(EditMessage.NOT_SENT_LOCKED, messages.getValue(Redemption.Reason.CANCELLED))
        assertEquals(EditMessage.NOT_SENT_MISMATCH, messages.getValue(Redemption.Reason.MISMATCH))
        assertEquals(EditMessage.NOT_SENT_RISK_CHANGED, messages.getValue(Redemption.Reason.RISK_CHANGED))
        assertEquals(EditMessage.NOT_SENT_EXPIRED, messages.getValue(Redemption.Reason.EXPIRED))
    }

    @Test
    fun anObjectThatCannotBeOpenedSaysWhy() = runTest(dispatcher) {
        val server = EditCluster()
        server.edits.failure = KubeFailure.Timeout
        val vm = viewModel(server)
        assertEquals(EditStep.OpenFailed(KubeFailure.Timeout), vm.step)
        server.edits.failure = null
        vm.onIntent(EditIntent.Retry)
        assertIs<EditStep.Editing>(vm.step)
    }

    companion object {
        fun useCases(rig: EditRig): EditUseCases = EditUseCases(
            rig.openEdit,
            rig.prepareEdit,
            rig.previewEdit,
            rig.applyEdit,
            rig.readEditConflict,
            rig.rebaseEdit,
            rig.requestWriteWindow,
            rig.observeClusters,
        )
    }
}
