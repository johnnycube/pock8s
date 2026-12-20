package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.edit.DiffLine
import io.github.johnnycube.pock8s.feature.detail.edit.TextEditor
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration

/** Outcomes as the independent review of A4b asked for them (L1, L4, L7). */
class ApplyOutcomeTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private val navigator = RecordingNavigator(Route.Home)
    private val editors = TextEditor.Companion.Factory()
    private val server = ApplyCluster()

    @AfterTest
    fun stop() = scope.cancel()

    private fun viewModel(): ApplyViewModel = server.useCases.viewModel(
        ApplyArgs(server.cluster, "shop"),
        navigator,
        SavedStateHandle(),
        editors,
        Duration.ZERO,
        scope,
        dispatcher,
    )

    private val ApplyViewModel.now: ApplyState get() = state.value

    /** L1: an unknown outcome is no failure: its own status, and its words stay above the text after Back. */
    @Test
    fun anUnknownOutcomeIsItsOwnStatusAndStaysAboveTheText() = runTest(dispatcher) {
        server.applyResult = WriteResult.Unknown(UnknownReason.READ_TIMEOUT)
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyReviewTest.SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        val review = assertIs<ApplyStep.Review>(vm.now.step)
        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertIs<ApplyStep.Unknown>(vm.now.step)
        assertEquals(ObjectStatus.Unknown, vm.now.objects[0].status)

        vm.onIntent(ApplyIntent.DismissUnknown)

        assertEquals(ApplyStep.Objects, vm.now.step)
        assertEquals(ObjectOutcome.Kind.UNKNOWN, vm.now.outcome?.kind)
        assertEquals(ObjectStatus.Unknown, vm.now.objects[0].status)
        assertEquals(1, server.writes.sent.size, "never sent again by itself")
    }

    /** L4: the gateway's own read before the dry run needs `get` to show the diff; the channel's needs it to check. */
    @Test
    fun aForbiddenReadOfThePreparationNeedsGetToShowWhatChanges() = runTest(dispatcher) {
        val query = AccessQuery("get", "", "configmaps", name = "settings")
        server.port.prepared = { ManifestPreparation.Failed(KubeFailure.Forbidden(query, "shop")) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyReviewTest.SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ObjectOutcome.Kind.NEEDS_GET_TO_SHOW, vm.now.outcome?.kind)
        assertTrue(server.writes.dryRuns.isEmpty())
    }

    /**
     * L5: the review shows what the server would store, its defaults included, in every view: the change list, the
     * lines and side by side. A diff drawn from the manifest would miss the value only the server sets.
     */
    @Test
    fun everyViewOfTheDiffIsTheServersAnswer() = runTest(dispatcher) {
        server.defaults = mapOf("zone" to "eu-central")
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyReviewTest.SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        val review = assertIs<ApplyStep.Review>(vm.now.step)

        assertTrue(review.preview.diff.entries.any { (it.after as? FieldNode.Text)?.value == "eu-central" }, "the change list")
        assertTrue(review.diff.lines.any { it is DiffLine.Added && "eu-central" in it.text }, "the lines")
        assertTrue(review.diff.sideBySide.any { (it.right as? DiffLine.Added)?.text?.contains("eu-central") == true }, "side by side")
    }

    /** L7: Back while the dry run runs ends it and returns to the text, as the edit screen does. */
    @Test
    fun backDuringACheckEndsItAndReturnsToTheText() = runTest(dispatcher) {
        val answer = CompletableDeferred<Unit>()
        server.writes.onSend = { answer.await() }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyReviewTest.SETTINGS))
        vm.onIntent(ApplyIntent.Review)
        assertIs<ApplyStep.Checking>(vm.now.step)

        vm.onIntent(ApplyIntent.Leave)

        assertEquals(ApplyStep.Objects, vm.now.step)
        assertEquals(false, vm.now.confirmingLeave, "Back from the check goes to the text, not off the screen")
        answer.complete(Unit)
        assertEquals(ApplyStep.Objects, vm.now.step, "the dry run's late answer shows nothing")
        assertEquals(ObjectStatus.NotPreviewed, vm.now.objects[0].status)
    }
}
