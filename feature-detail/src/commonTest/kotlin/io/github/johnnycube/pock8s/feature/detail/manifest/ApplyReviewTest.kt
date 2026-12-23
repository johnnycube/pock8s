package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.edit.EditMessage
import io.github.johnnycube.pock8s.feature.detail.edit.TextEditor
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
import kotlin.time.Duration

/**
 * The review and the apply of a manifest's objects (M4-8 A4b, design 4 and 5): one object at a time through its dry run,
 * its diff, the receipt and the confirmation the sheet makes, and every way that can end. And the forgeries: no apply
 * without a review, after a change of the text, with another object's receipt, after the app went to the background,
 * twice on one confirmation; no `force` without a conflict on screen, and none for a webhook's 409.
 */
class ApplyReviewTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private val navigator = RecordingNavigator(Route.Home)
    private val editors = TextEditor.Companion.Factory()
    private var server = ApplyCluster()

    @AfterTest
    fun stop() = scope.cancel()

    private fun viewModel(savedState: SavedStateHandle = SavedStateHandle()): ApplyViewModel =
        server.useCases.viewModel(ApplyArgs(server.cluster, "shop"), navigator, savedState, editors, Duration.ZERO, scope, dispatcher)

    private val draft: TextEditor get() = editors.last!!
    private val ApplyViewModel.now: ApplyState get() = state.value

    private fun ApplyViewModel.review(): ApplyStep.Review = assertIs<ApplyStep.Review>(now.step, now.toString())

    private fun ApplyViewModel.reviewObject(index: Int): ApplyStep.Review {
        onIntent(ApplyIntent.Select(index))
        onIntent(ApplyIntent.Review)
        return review()
    }

    private fun accept(review: ApplyStep.Review, held: Boolean = false): Confirmation = Confirmation.DiffAccepted(
        review.preview.receipt,
        held = held,
    )

    private val settings = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")

    @Test
    fun aNewObjectIsAppliedThroughItsDryRunReceiptAndConfirmation() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        assertTrue(vm.now.canReview)

        val review = vm.reviewObject(0)
        assertTrue(review.preview.manifest.isNew)
        assertEquals(ObjectStatus.New, vm.now.objects[0].status)
        assertIs<Friction.DiffConfirm>(review.preview.friction)
        assertTrue(review.diff.lines.isNotEmpty(), "a new object is drawn as its stored YAML")
        assertTrue(server.writes.sent.isEmpty(), "a review sends nothing")
        val dryRun = server.writes.dryRuns.single()

        vm.onIntent(ApplyIntent.Confirm(accept(review)))

        val sent = server.writes.sent.single()
        assertEquals(dryRun.body, sent.body, "the apply carries the dry run's bytes")
        assertFalse("resourceVersion" in sent.body.orEmpty())
        assertFalse(sent.force)
        assertEquals(ApplyStep.Objects, vm.now.step)
        assertEquals(ObjectOutcome.Kind.APPLIED, vm.now.outcome?.kind)
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)

        // The same manifest with one value changed: the object exists now, its version is in the body.
        draft.replace("mode: fast", "mode: slow")
        assertEquals(ObjectStatus.NotPreviewed, vm.now.objects[0].status, "a changed document is not the one applied")
        val change = vm.reviewObject(0)
        assertFalse(change.preview.manifest.isNew)
        assertEquals(ObjectStatus.Changes(1), vm.now.objects[0].status)
        assertEquals(1, change.preview.diff.entries.size)
        vm.onIntent(ApplyIntent.Confirm(accept(change)))
        assertEquals(2, server.writes.sent.size)
        assertTrue("\"resourceVersion\":\"1\"" in server.writes.sent.last().body.orEmpty())
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)
    }

    @Test
    fun anAppliedObjectStaysAppliedWhileTheNextIsReviewed() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        vm.onIntent(ApplyIntent.Confirm(accept(vm.reviewObject(0))))
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)

        // Typing in the second document reads the text again; the first is as it was applied.
        draft.replace("mode: fast", "mode: slow")
        assertEquals(listOf(ObjectStatus.Applied, ObjectStatus.NotPreviewed), vm.now.objects.map { it.status })
        val second = vm.reviewObject(1)
        assertEquals("other", second.preview.manifest.ref.namespace, "the manifest's namespace wins over the default")
        vm.onIntent(ApplyIntent.Confirm(accept(second)))
        assertEquals(listOf(ObjectStatus.Applied, ObjectStatus.Applied), vm.now.objects.map { it.status })
    }

    @Test
    fun nothingIsAppliedWithoutAReviewOnScreen() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        val review = vm.reviewObject(0)
        val confirmation = accept(review)

        // Back to the text: the review is gone, and its confirmation with it.
        vm.onIntent(ApplyIntent.BackToEditor)
        vm.onIntent(ApplyIntent.Confirm(confirmation))
        // A change of the text drops a review on screen (S21).
        val again = vm.reviewObject(0)
        draft.replace("mode: fast", "mode: fast ")
        assertEquals(ApplyStep.Objects, vm.now.step)
        vm.onIntent(ApplyIntent.Confirm(accept(again)))
        // Force without a conflict on screen does nothing.
        vm.onIntent(ApplyIntent.Force)
        vm.onIntent(ApplyIntent.LeaveToOwners)

        assertTrue(server.writes.sent.isEmpty())
        assertTrue(server.writes.dryRuns.none { it.force })
    }

    @Test
    fun anotherObjectsReceiptConfirmsNothing() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        val first = vm.reviewObject(0)
        vm.onIntent(ApplyIntent.BackToEditor)
        vm.reviewObject(1)

        vm.onIntent(ApplyIntent.Confirm(accept(first)))

        // The guard holds the receipt for other bytes: a new dry run of this object, nothing sent.
        assertTrue(server.writes.sent.isEmpty())
        assertEquals(ObjectOutcome.Kind.DRY_RUN_AGAIN, vm.now.outcome?.kind)
        assertEquals(1, vm.now.outcome?.index)
    }

    @Test
    fun oneConfirmationSendsOnce() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        val confirmation = accept(vm.reviewObject(0))
        vm.onIntent(ApplyIntent.Confirm(confirmation))
        vm.onIntent(ApplyIntent.Confirm(confirmation))
        assertEquals(1, server.writes.sent.size)
    }

    @Test
    fun aTripToTheBackgroundAsksForANewDryRun() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        val review = vm.reviewObject(0)
        // The app went to the background (or locked): the window and the receipt's epoch end.
        server.rig.authority.window.closeAll()

        vm.onIntent(ApplyIntent.Confirm(accept(review)))

        assertTrue(server.writes.sent.isEmpty())
        assertEquals(ObjectOutcome.Kind.DRY_RUN_AGAIN, vm.now.outcome?.kind)
        assertTrue(vm.now.outcome!!.previewAgain)
        val again = vm.reviewObject(0)
        vm.onIntent(ApplyIntent.Confirm(accept(again)))
        assertEquals(1, server.writes.sent.size)
    }

    @Test
    fun aLapseReturnsToTheSameReview() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        val review = vm.reviewObject(0)
        server.applyResult = WriteResult.Lapsed
        vm.onIntent(ApplyIntent.Confirm(accept(review)))
        assertEquals(EditMessage.LAPSED, vm.now.message)
        assertEquals(review.preview, vm.review().preview)
    }

    @Test
    fun aFieldManagerConflictOffersLeaveAndForceAndNoConfirmation() = runTest(dispatcher) {
        server.store(settings, SETTINGS)
        val owned = listOf(FieldManagerConflict(".data.mode", "helm", "Apply"))
        server.owners[settings] = owned
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS.replace("mode: fast", "mode: slow")))
        vm.onIntent(ApplyIntent.Review)

        val conflict = assertIs<ApplyStep.Conflict>(vm.now.step)
        assertEquals(owned, conflict.owned)
        assertEquals(ObjectStatus.Conflict, vm.now.objects[0].status)
        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted()))
        assertTrue(server.writes.sent.isEmpty())

        // Force: its own dry run with force, T3, the name typed.
        vm.onIntent(ApplyIntent.Force)
        val forced = vm.review()
        assertTrue(forced.preview.forced)
        assertEquals(owned, forced.preview.takesOver)
        assertIs<Friction.TypedConfirmation>(forced.preview.friction)
        assertTrue(server.writes.dryRuns.last().force)
        vm.onIntent(ApplyIntent.Confirm(Confirmation.Typed("settings", forced.preview.receipt)))
        assertTrue(server.writes.sent.single().force)
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)
    }

    @Test
    fun leavingTheFieldsTakesThemOutOfTheTextAndReviewsWithoutForce() = runTest(dispatcher) {
        server.store(settings, SETTINGS.replace("mode: fast", "mode: old"))
        server.owners[settings] =
            listOf(FieldManagerConflict(".data.mode", "helm", "Apply"), FieldManagerConflict(".data.x", "helm", "Apply"))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS + "  colour: red\n"))
        vm.onIntent(ApplyIntent.Review)
        assertIs<ApplyStep.Conflict>(vm.now.step)
        server.leaves(SETTINGS, listOf(7..7), unplaced = listOf(FieldManagerConflict(".data.x", "helm", "Apply")))

        vm.onIntent(ApplyIntent.LeaveToOwners)

        assertEquals(SETTINGS, draft.text)
        assertTrue(draft.canUndo, "undo brings the fields back")
        assertEquals(ApplyStep.Objects, vm.now.step)
        val outcome = vm.now.outcome!!
        assertEquals(ObjectOutcome.Kind.FIELDS_LEFT, outcome.kind)
        assertEquals(1, outcome.unplacedFields.size)
        assertTrue(outcome.previewAgain)
        server.owners.clear()
        val review = vm.reviewObject(0)
        assertFalse(review.preview.forced)
        assertTrue(server.writes.dryRuns.none { it.force })
    }

    @Test
    fun aWebhooksConflictIsARefusalWithNoForce() = runTest(dispatcher) {
        server.dryRunFailure = KubeFailure.AdmissionDenied(
            409,
            "admission webhook \"guard.example.com\" denied the request: busy",
            listOf(InvalidCause("data.mode", "FieldManagerConflict", "owned")),
            byWebhookOrPolicy = true,
        )
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.Review)

        val outcome = vm.now.outcome!!
        assertEquals(ObjectOutcome.Kind.REFUSED, outcome.kind)
        assertEquals(ApplyStep.Objects, vm.now.step)
        assertEquals(6, outcome.causes.single().line, "the cause at its line of the text")
        assertEquals(ObjectStatus.Failed, vm.now.objects[0].status)
        vm.onIntent(ApplyIntent.Force)
        assertTrue(server.writes.dryRuns.none { it.force })
    }

    @Test
    fun aConflictThatNamesNoFieldIsNeverForced() = runTest(dispatcher) {
        server.dryRunFailure = KubeFailure.Conflict(ConflictReason.Unlisted)
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ObjectOutcome.Kind.UNLISTED, vm.now.outcome?.kind)
        assertEquals(ApplyStep.Objects, vm.now.step)
        vm.onIntent(ApplyIntent.Force)
        assertTrue(server.writes.dryRuns.none { it.force })
    }

    @Test
    fun theObjectChangedSinceThePreview() = runTest(dispatcher) {
        server.store(settings, SETTINGS)
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS.replace("mode: fast", "mode: slow")))
        val review = vm.reviewObject(0)
        server.beforeApply = { server.store(settings, SETTINGS.replace("mode: fast", "mode: other")) }

        vm.onIntent(ApplyIntent.Confirm(accept(review)))

        assertEquals(ObjectOutcome.Kind.STALE, vm.now.outcome?.kind)
        assertTrue(vm.now.outcome!!.atApply)
        server.beforeApply = {}
        val again = vm.reviewObject(0)
        vm.onIntent(ApplyIntent.Confirm(accept(again)))
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)
    }

    @Test
    fun anObjectCreatedSinceTheCheckIsNoNewObject() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        // Someone creates it between the check and the dry run: the dry run's answer names their manager.
        server.writes.onSend = { if (server.objects.isEmpty()) server.store(settings, SETTINGS) }
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ObjectOutcome.Kind.EXISTS_NOW, vm.now.outcome?.kind)
        assertTrue(server.writes.sent.isEmpty())
    }

    @Test
    fun anObjectCreatedBeforeTheApplyIsSaid() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        val review = vm.reviewObject(0)
        server.beforeApply = { server.store(settings, SETTINGS) }
        vm.onIntent(ApplyIntent.Confirm(accept(review)))
        assertEquals(ObjectOutcome.Kind.APPLIED_APPEARED, vm.now.outcome?.kind)
    }

    @Test
    fun aDryRunThatChangesNothingOffersNoApply() = runTest(dispatcher) {
        server.store(settings, SETTINGS)
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ObjectOutcome.Kind.NO_CHANGE, vm.now.outcome?.kind)
        assertEquals(ObjectStatus.NoChange, vm.now.objects[0].status)
        assertEquals(ApplyStep.Objects, vm.now.step)
    }

    @Test
    fun theChannelsGetBeforeANewObjectNeedsItsPermission() = runTest(dispatcher) {
        server.dryRunFailure = KubeFailure.Forbidden(AccessQuery("get", "", "configmaps", name = "settings"), "shop")
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ObjectOutcome.Kind.NEEDS_GET, vm.now.outcome?.kind)
    }

    @Test
    fun aMissingNamespaceThatTheManifestMakesPointsAtItsDocument() = runTest(dispatcher) {
        // The channel names the namespace of a 404 of an apply (k3s 1.37: `namespaces "shop" not found`, M4-8 A5).
        server.dryRunFailure = KubeFailure.NotFound(ObjectRef(GroupKind.NAMESPACE, null, "shop"))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.THREE))
        vm.onIntent(ApplyIntent.Select(1))
        vm.onIntent(ApplyIntent.Review)
        val outcome = vm.now.outcome!!
        assertEquals(ObjectOutcome.Kind.NAMESPACE_MISSING, outcome.kind)
        assertEquals(0, outcome.namespaceDocument, "the Namespace of the same text: apply that one first")
    }

    /**
     * A namespace that is written right but does not exist, and that no document of the text makes (M4-8 A5): the dry run
     * says the namespace is missing, naming it, and points at no document. Before A5 it read "The object does not exist".
     */
    @Test
    fun aMissingNamespaceThatNoDocumentMakesIsNamed() = runTest(dispatcher) {
        server.dryRunFailure = KubeFailure.NotFound(ObjectRef(GroupKind.NAMESPACE, null, "shop"))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        val outcome = vm.now.outcome!!
        assertEquals(ObjectOutcome.Kind.NAMESPACE_MISSING, outcome.kind)
        assertEquals(null, outcome.namespaceDocument)
        assertEquals(ObjectRef(GroupKind.NAMESPACE, null, "shop"), (outcome.failure as KubeFailure.NotFound).ref)
    }

    @Test
    fun aDryRunWithoutAnAnswerDidNotFinish() = runTest(dispatcher) {
        server.writes.result = { WriteResult.Unknown(UnknownReason.NO_ANSWER) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ObjectOutcome.Kind.NOT_FINISHED, vm.now.outcome?.kind)
        assertTrue(vm.now.outcome!!.previewAgain)
    }

    @Test
    fun anUnknownOutcomeIsNeverSentAgain() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        val review = vm.reviewObject(0)
        server.applyResult = WriteResult.Unknown(UnknownReason.READ_TIMEOUT)
        vm.onIntent(ApplyIntent.Confirm(accept(review)))
        assertEquals(ApplyStep.Unknown(0), vm.now.step)
        vm.onIntent(ApplyIntent.Confirm(accept(review)))
        vm.onIntent(ApplyIntent.DismissUnknown)
        assertEquals(ApplyStep.Objects, vm.now.step)
        assertEquals(ObjectStatus.Unknown, vm.now.objects[0].status)
        assertEquals(1, server.writes.sent.size)
    }

    @Test
    fun theServerRefusingTheApplyIsSaidAsSuch() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        val review = vm.reviewObject(0)
        server.applyResult = WriteResult.Failed(KubeFailure.Invalid(emptyList()))
        vm.onIntent(ApplyIntent.Confirm(accept(review)))
        val outcome = vm.now.outcome!!
        assertEquals(ObjectOutcome.Kind.REFUSED, outcome.kind)
        assertTrue(outcome.atApply)
    }

    /** The app locks while the window's prompt shows: the prompt closes with it, and no dry run follows. */
    @Test
    fun aLockWhileTheWindowsPromptShowsClosesIt() = runTest(dispatcher) {
        server = ApplyCluster { it.prod.id }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ApplyStep.NeedsWindow(0), vm.now.step)
        var showing = false
        var closed = false
        server.rig.reauth = {
            showing = true
            try {
                awaitCancellation()
            } finally {
                closed = true
            }
        }
        vm.onIntent(ApplyIntent.OpenWindow)
        assertTrue(showing)
        server.rig.authority.lockApp()
        assertTrue(closed, "the prompt closed at the lock")
        assertFalse(server.rig.authority.window.isOpen(server.rig.prod.id))
        assertTrue(server.writes.dryRuns.isEmpty())
    }

    @Test
    fun productionAsksForTheWindowAndHoldsTheConfirmation() = runTest(dispatcher) {
        server = ApplyCluster { it.prod.id }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ApplyStep.NeedsWindow(0), vm.now.step)
        assertTrue(server.writes.dryRuns.isEmpty())

        vm.onIntent(ApplyIntent.OpenWindow)

        val review = vm.review()
        assertEquals(Friction.DiffConfirm(holdToConfirm = true), review.preview.friction)
        vm.onIntent(ApplyIntent.Confirm(accept(review, held = true)))
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)
    }

    @Test
    fun aClosedWindowReturnsToTheSameReview() = runTest(dispatcher) {
        server = ApplyCluster { it.prod.id }
        server.rig.openWindow()
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        val review = vm.reviewObject(0)
        server.rig.authority.window.close(server.cluster)
        vm.onIntent(ApplyIntent.Confirm(accept(review, held = true)))
        assertTrue(vm.review().windowClosed)
        assertEquals(EditMessage.WINDOW_CLOSED, vm.now.message)
        assertTrue(server.writes.sent.isEmpty())

        vm.onIntent(ApplyIntent.OpenWindow)
        val reopened = vm.review()
        assertFalse(reopened.windowClosed)
        vm.onIntent(ApplyIntent.Confirm(accept(reopened, held = true)))
        assertEquals(1, server.writes.sent.size)
    }

    @Test
    fun aProcessDeathKeepsNoReviewAndNoText() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val vm = viewModel(saved)
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.onIntent(ApplyIntent.ShowDiff(io.github.johnnycube.pock8s.feature.detail.edit.DiffView.UNIFIED))
        val review = vm.reviewObject(0)

        val restored = viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }))
        assertEquals(ApplyStep.NotStored, restored.now.step)
        restored.onIntent(ApplyIntent.Confirm(accept(review)))
        restored.onIntent(ApplyIntent.Review)
        assertTrue(server.writes.sent.isEmpty())
        assertEquals(setOf(ApplyViewModel.OPEN_KEY, ApplyViewModel.VIEW_KEY), saved.keys())
        for (key in saved.keys()) assertFalse("settings" in saved.get<Any?>(key).toString())
        assertEquals(io.github.johnnycube.pock8s.feature.detail.edit.DiffView.UNIFIED, restored.now.diffView)
    }

    @Test
    fun aReviewsStateNamesNothingOfTheManifest() = runTest(dispatcher) {
        server.warnings = listOf("settings-warning")
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        vm.reviewObject(0)
        val printed = vm.now.toString()
        for (word in listOf("settings", "shop", "fast", "ConfigMap")) assertFalse(word in printed, printed)
        server.dryRunFailure = KubeFailure.AdmissionDenied(403, "policy says settings is fast", byWebhookOrPolicy = true)
        vm.onIntent(ApplyIntent.BackToEditor)
        vm.onIntent(ApplyIntent.Review)
        val refused = vm.now.toString()
        for (word in listOf("settings", "fast", "policy")) assertFalse(word in refused, refused)
    }

    @Test
    fun aLockEndsARunningCheckAsNotFinished() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SETTINGS))
        server.writes.onSend = { server.vault.lock() }
        vm.onIntent(ApplyIntent.Review)
        assertNull(vm.now.reviewing)
        assertEquals(ObjectOutcome.Kind.NOT_FINISHED, vm.now.outcome?.kind)
        assertTrue(server.writes.sent.isEmpty())
    }

    @Test
    fun anAppliedDefinitionReadsTheTextAgain() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(CRD))
        val reads = server.reads.size
        val review = vm.reviewObject(0)
        vm.onIntent(ApplyIntent.Confirm(Confirmation.Typed("widgets.example.com", review.preview.receipt)))
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)
        assertEquals(reads + 1, server.reads.size, "the text is read again for the kinds the definition serves")
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status, "the applied object keeps its status")
    }

    companion object {
        val SETTINGS = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
            data:
              mode: fast
        """.trimIndent() + "\n"

        val CRD = """
            apiVersion: apiextensions.k8s.io/v1
            kind: CustomResourceDefinition
            metadata:
              name: widgets.example.com
            spec:
              group: example.com
        """.trimIndent() + "\n"
    }
}
