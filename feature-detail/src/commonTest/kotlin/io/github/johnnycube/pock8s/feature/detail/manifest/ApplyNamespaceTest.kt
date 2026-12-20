package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.edit.TextEditor
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * The default namespace and the review (M4-8 A4b review, M1): an object that names no namespace goes to the default, so
 * a new default makes it another object. A review, its window's question or its conflict is of the object in the old
 * default: choosing another drops it, and a status holds for the object in the namespace it was reviewed or applied in,
 * never for the same text in another.
 */
class ApplyNamespaceTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private val editors = TextEditor.Companion.Factory()
    private val server = ApplyCluster()

    @AfterTest
    fun stop() = scope.cancel()

    private fun viewModel(): ApplyViewModel = server.useCases.viewModel(
        ApplyArgs(server.cluster, "shop"),
        RecordingNavigator(Route.Home),
        SavedStateHandle(),
        editors,
        Duration.ZERO,
        scope,
        dispatcher,
    )

    private val ApplyViewModel.now: ApplyState get() = state.value
    private val draft: TextEditor get() = editors.last!!

    private fun ApplyViewModel.reviewed(): ApplyStep.Review {
        onIntent(ApplyIntent.Paste(ApplyReviewTest.SETTINGS))
        onIntent(ApplyIntent.Select(0))
        onIntent(ApplyIntent.Review)
        return assertIs<ApplyStep.Review>(now.step)
    }

    /** The reviewer's probe: the apply went to shop while the list said "applied" in other. */
    @Test
    fun aNewDefaultDropsTheReviewOnScreenAndItsReceiptConfirmsNothing() = runTest(dispatcher) {
        val vm = viewModel()
        val review = vm.reviewed()

        vm.onIntent(ApplyIntent.ChooseNamespace(true))
        vm.onIntent(ApplyIntent.SetNamespace("other"))

        assertEquals(ApplyStep.Objects, vm.now.step, "back to the text: the review was of the object in shop")
        assertEquals("other", vm.now.objects[0].namespace)
        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertTrue(server.writes.sent.isEmpty(), "nothing applied, to shop or to other")
        assertEquals(ObjectStatus.NotPreviewed, vm.now.objects[0].status)
    }

    @Test
    fun aNewDefaultDropsAConflictOnScreen() = runTest(dispatcher) {
        server.store(ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings"), ApplyReviewTest.SETTINGS.replace("fast", "slow"))
        server.owners[ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")] = listOf(FieldManagerConflict(".data.mode", "kubectl", "Update"))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyReviewTest.SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertIs<ApplyStep.Conflict>(vm.now.step)

        vm.onIntent(ApplyIntent.SetNamespace("other"))

        assertEquals(ApplyStep.Objects, vm.now.step)
        vm.onIntent(ApplyIntent.Force)
        assertTrue(server.writes.dryRuns.none { it.force }, "no force from a conflict no longer on screen")
        assertEquals(ObjectStatus.NotPreviewed, vm.now.objects[0].status, "the conflict was in shop")
    }

    @Test
    fun aStatusHoldsForTheNamespaceTheObjectWasAppliedIn() = runTest(dispatcher) {
        val vm = viewModel()
        val review = vm.reviewed()
        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)

        vm.onIntent(ApplyIntent.SetNamespace("other"))
        assertEquals(ObjectStatus.NotPreviewed, vm.now.objects[0].status, "the same text in other was never applied")

        vm.onIntent(ApplyIntent.SetNamespace("shop"))
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status, "in shop it was")
    }

    @Test
    fun anApplyIsMarkedOnTheTextItSentNotOnTheTextTypedMeanwhile() = runTest(dispatcher) {
        val vm = viewModel()
        val review = vm.reviewed()
        // The user types while the apply is out: the reading of the new text comes in before the answer.
        server.beforeApply = { draft.replace("mode: fast", "mode: slow") }

        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))

        assertEquals(ObjectOutcome.Kind.APPLIED, vm.now.outcome?.kind)
        assertEquals(ObjectStatus.NotPreviewed, vm.now.objects[0].status, "the text on screen is not what was applied")
        draft.replace("mode: slow", "mode: fast")
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status, "the text that was applied")
    }

    @Test
    fun theDefaultCannotChangeWhileAnApplyIsOut() = runTest(dispatcher) {
        val vm = viewModel()
        val review = vm.reviewed()
        server.beforeApply = { vm.onIntent(ApplyIntent.SetNamespace("other")) }

        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))

        assertEquals("shop", vm.now.defaultNamespace, "the apply on its way is to shop")
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)
    }

    /** A typed default must be a name a namespace can have; anything else changes nothing (brief: typed namespace). */
    @Test
    fun aTypedDefaultMustBeANamespaceName() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyReviewTest.SETTINGS))
        for (typed in listOf("Shop", "shop_1", "-shop", "shop-", "a".repeat(64), "shop/../x", "sh op")) {
            vm.onIntent(ApplyIntent.ChooseNamespace(true))
            vm.onIntent(ApplyIntent.SetNamespace(typed))
            assertEquals("shop", vm.now.defaultNamespace, typed)
        }
        vm.onIntent(ApplyIntent.SetNamespace("team-a1"))
        assertEquals("team-a1", vm.now.defaultNamespace)
        vm.onIntent(ApplyIntent.SetNamespace(" ${"b".repeat(63)} "))
        assertEquals("b".repeat(63), vm.now.defaultNamespace)
    }

    /**
     * The reviewer's probe (re-review L-b): an unknown outcome of the object in shop does not stay above the object in
     * other, once the default moved after the outcome was dismissed.
     */
    @Test
    fun aNewDefaultClearsTheOutcomeOfTheObjectInTheOldOne() = runTest(dispatcher) {
        val vm = viewModel()
        val review = vm.reviewed()
        server.applyResult = WriteResult.Unknown(UnknownReason.NO_ANSWER)
        server.beforeApply = { vm.onIntent(ApplyIntent.SetNamespace("other")) }
        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertIs<ApplyStep.Unknown>(vm.now.step)
        vm.onIntent(ApplyIntent.SetNamespace("other"))
        assertEquals("shop", vm.now.defaultNamespace, "not while unknown")
        vm.onIntent(ApplyIntent.DismissUnknown)
        assertEquals(ObjectOutcome.Kind.UNKNOWN, vm.now.outcome?.kind)

        vm.onIntent(ApplyIntent.SetNamespace("shop"))
        assertEquals(ObjectOutcome.Kind.UNKNOWN, vm.now.outcome?.kind, "the same default changes nothing")
        vm.onIntent(ApplyIntent.SetNamespace("other"))

        assertEquals("other", vm.now.defaultNamespace)
        assertEquals(ObjectStatus.NotPreviewed, vm.now.objects[0].status)
        assertNull(vm.now.outcome)
    }

    /** The reviewer's probe (re-review L-b): a typed name that is no namespace name changes nothing, the review included. */
    @Test
    fun aRejectedTypedNameKeepsTheReview() = runTest(dispatcher) {
        val vm = viewModel()
        val review = vm.reviewed()

        vm.onIntent(ApplyIntent.SetNamespace("Not_A_Name"))
        assertEquals("shop", vm.now.defaultNamespace)
        assertEquals(review, vm.now.step, "a name that changes nothing keeps the review")
        vm.onIntent(ApplyIntent.SetNamespace("shop"))
        assertEquals(review, vm.now.step, "nor does the default it already has")

        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertEquals(ObjectStatus.Applied, vm.now.objects[0].status)
    }

    /** The reviewer's probe: a new default while the write window's prompt is up leaves no dry run in the old one. */
    @Test
    fun aNewDefaultDuringTheWindowsPromptReviewsNothing() = runTest(dispatcher) {
        val prod = ApplyCluster { it.prod.id }
        val vm = prod.useCases.viewModel(
            ApplyArgs(prod.cluster, "shop"),
            RecordingNavigator(Route.Home),
            SavedStateHandle(),
            editors,
            Duration.ZERO,
            scope,
            dispatcher,
        )
        vm.onIntent(ApplyIntent.Paste(ApplyReviewTest.SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ApplyStep.NeedsWindow(0), vm.now.step)
        val prompt = prod.rig.reauth
        prod.rig.reauth = { purpose ->
            vm.onIntent(ApplyIntent.SetNamespace("other"))
            prompt(purpose)
        }

        vm.onIntent(ApplyIntent.OpenWindow)

        assertEquals(ApplyStep.Objects, vm.now.step, "no review of the object in shop after the default moved to other")
        assertEquals(0, prod.writes.dryRuns.size, "no dry run in shop after the default moved")
    }
}
