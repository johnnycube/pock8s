package io.github.johnnycube.pock8s.feature.helm

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RevealedHelmValues
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.HelmFixtures
import io.github.johnnycube.pock8s.domain.usecase.helm.DiffHelmRevisions
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * One release: the history, the revision read with its manifest sealed or withheld, the bounded diff, and the values
 * behind the reveal of the storage Secret, dropped at every end. Every reveal test names a breach it keeps out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HelmReleaseViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = HelmHarness()
    private val ticks = MutableSharedFlow<Unit>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        harness.release(3)
        harness.decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-a", 3, VALUES, NOTES, DEFAULTS) }
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.release(revision: Int? = null, savedState: SavedStateHandle = SavedStateHandle()): HelmReleaseViewModel =
        harness.releaseViewModel(
            dispatcher,
            CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext.job)),
            ticks,
            revision,
            savedState,
        )

    private val HelmReleaseViewModel.reveal: HelmRevealModel get() = state.value.reveal

    /** The Values tab, then Show values: the only place the reveal opens. */
    private fun HelmReleaseViewModel.showValues() {
        onIntent(HelmReleaseIntent.SelectTab(HelmTab.VALUES))
        onIntent(HelmReleaseIntent.ShowValues)
    }

    @Test
    fun theHistoryIsReadThenTheNewestRevision() = runTest(dispatcher) {
        val viewModel = release()
        val state = viewModel.state.value
        assertEquals(listOf(3, 2, 1), state.entries.map { it.revision })
        assertEquals(3, state.revision)
        val read = assertIs<HelmReadState.Read>(state.read).release
        assertEquals(3, read.entry.revision)
        assertEquals(listOf(Triple("team-a", "web", 3)), harness.storage.reads, "one GET, of the revision shown")
        assertEquals(2, state.previous(3))
        assertNull(state.previous(1))
    }

    @Test
    fun theHistoryAndTheRevisionKnowWhenTheyWereAnswered() = runTest(dispatcher) {
        val viewModel = release()
        val opened = harness.time.now()
        assertEquals(opened, viewModel.state.value.answeredAt)

        harness.time.advanceBy(12.minutes)
        viewModel.onIntent(HelmReleaseIntent.SelectRevision(2))
        assertEquals(opened + 12.minutes, viewModel.state.value.answeredAt, "the revision was read now")
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.HISTORY))
        assertEquals(opened, viewModel.state.value.answeredAt, "the history was not")
    }

    @Test
    fun anotherRevisionIsReadAndSavedButNoValue() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val viewModel = release(savedState = saved)
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.HISTORY))
        viewModel.onIntent(HelmReleaseIntent.SelectRevision(1))

        assertEquals(1, assertIs<HelmReadState.Read>(viewModel.state.value.read).release.entry.revision)
        assertEquals(setOf("helm.tab", "helm.revision"), saved.keys(), "the tab and the revision, nothing of a value")

        val restored = release(savedState = saved)
        assertEquals(HelmTab.HISTORY, restored.state.value.tab)
        assertEquals(1, restored.state.value.revision)
    }

    @Test
    fun aRouteWithARevisionOpensThatRevision() = runTest(dispatcher) {
        assertEquals(2, release(revision = 2).state.value.revision)
    }

    @Test
    fun aManifestThatCannotBeSealedIsWithheldWithItsReason() = runTest(dispatcher) {
        harness.session.manifests.sealing = { _, _ -> ManifestSealing.Refused(ManifestProblem(ManifestProblem.Kind.TOO_LARGE)) }
        val read = assertIs<HelmReadState.Read>(release().state.value.read).release
        assertEquals(HelmManifest.Withheld(ManifestProblem.Kind.TOO_LARGE), read.manifest)
        assertEquals(null, read.owner, "a withheld manifest names no owner")
    }

    @Test
    fun aRefusedRevisionSaysWhy() = runTest(dispatcher) {
        harness.decoder.decoding = { HelmDecoding.Refused(HelmRefusal.INFLATED_TOO_LARGE) }
        assertEquals(HelmReadState.Refused(HelmRefusal.INFLATED_TOO_LARGE), release().state.value.read)
    }

    @Test
    fun aFailedHistoryFailsTheScreenAndRetryReadsAgain() = runTest(dispatcher) {
        harness.storage.failure = KubeFailure.Unreachable("down")
        val viewModel = release()
        assertIs<HelmHistoryState.Failed>(viewModel.state.value.history)
        assertIs<HelmReadState.Failed>(viewModel.state.value.read)

        harness.storage.failure = null
        viewModel.onIntent(HelmReleaseIntent.Retry)
        assertIs<HelmReadState.Read>(viewModel.state.value.read)
    }

    /** Refresh on the page: the history and the revision shown again, which an upgrade meanwhile changed. */
    @Test
    fun aRefreshReadsTheHistoryAndTheShownRevisionAgain() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.HISTORY))
        harness.time.advanceBy(3.hours)
        harness.storage.entries.clear()
        harness.release(4)

        viewModel.onIntent(HelmReleaseIntent.Retry)

        val state = viewModel.state.value
        assertEquals(listOf(4, 3, 2, 1), state.entries.map { it.revision })
        assertEquals(3, state.revision, "the page stays on the revision the user reads")
        assertEquals(harness.time.now(), state.historyAt)
        assertEquals(harness.time.now(), state.readAt)
        assertEquals(HelmDiffState.None, state.diff, "a diff of before is computed again when its tab opens")
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))
        assertIs<HelmDiffState.Shown>(viewModel.state.value.diff)
    }

    /** The values shown belong to the read they were verified for: a refresh closes them, as another revision does. */
    @Test
    fun aRefreshEndsTheReveal() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.showValues()
        val held = held(viewModel)

        viewModel.onIntent(HelmReleaseIntent.Retry)

        assertEnded(viewModel, held, RevealEnd.HIDDEN)
    }

    @Test
    fun theFluxOwnerOpensItsHelmReleaseReadOnly() = runTest(dispatcher) {
        harness.decoder.owning = { HelmOwner.Flux("flux-system", "web") }
        val viewModel = release()
        viewModel.onIntent(HelmReleaseIntent.OpenOwner)
        assertEquals<Route>(
            Route.Detail(harness.cluster, ObjectRef(GroupKind("helm.toolkit.fluxcd.io", "HelmRelease"), "flux-system", "web")),
            harness.navigator.drilled.single(),
        )
    }

    @Test
    fun theDiffComparesARevisionWithTheOneBefore() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))

        val shown = assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff
        assertEquals(2 to 3, shown.from to shown.to)
        assertEquals(0, shown.truncated)
        assertTrue(viewModel.state.value.diff.let { it is HelmDiffState.Shown && it.sideBySide.isNotEmpty() })

        viewModel.onIntent(HelmReleaseIntent.DiffWithPrevious(2))
        val second = assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff
        assertEquals(1 to 2, second.from to second.to)

        viewModel.onIntent(HelmReleaseIntent.SelectRevision(1))
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))
        assertEquals(HelmDiffState.None, viewModel.state.value.diff, "the oldest revision has nothing before it")
    }

    @Test
    fun anyOlderRevisionCanBeComparedAndTheChoiceIsSaved() = runTest(dispatcher) {
        harness.storage.entries.clear()
        harness.release(5)
        val saved = SavedStateHandle()
        val viewModel = release(savedState = saved)
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))
        assertEquals(listOf(4, 3, 2, 1), viewModel.state.value.comparable)
        assertEquals(4 to 5, viewModel.state.value.diffFrom to viewModel.state.value.diffTo)

        // The last revision known to work against the newest, in one diff.
        viewModel.onIntent(HelmReleaseIntent.CompareWith(2))
        val shown = assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff
        assertEquals(2 to 5, shown.from to shown.to)
        assertEquals(2, viewModel.state.value.diffFrom)

        // A revision that is not older, or not in the history, is no choice.
        viewModel.onIntent(HelmReleaseIntent.CompareWith(5))
        viewModel.onIntent(HelmReleaseIntent.CompareWith(9))
        assertEquals(2 to 5, assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff.let { it.from to it.to })

        // A restored screen compares the same pair.
        val restored = release(savedState = saved)
        assertEquals(2 to 5, assertIs<HelmDiffState.Shown>(restored.state.value.diff).diff.let { it.from to it.to })

        // Diff with previous from the history, or another revision shown, drops the choice.
        viewModel.onIntent(HelmReleaseIntent.DiffWithPrevious(4))
        assertEquals(3 to 4, assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff.let { it.from to it.to })
        viewModel.onIntent(HelmReleaseIntent.CompareWith(1))
        assertEquals(1 to 4, assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff.let { it.from to it.to })
        viewModel.onIntent(HelmReleaseIntent.SelectRevision(3))
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))
        assertEquals(2 to 3, assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff.let { it.from to it.to })
    }

    @Test
    fun theDiffIsBounded() = runTest(dispatcher) {
        harness.storage.entries.clear()
        harness.release(3) { revision -> (1..8_000).joinToString("\n") { "line-$revision-$it: x" } }
        val viewModel = release()
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))
        val shown = assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff
        assertEquals(DiffHelmRevisions.MAX_LINES, shown.lines.size)
        assertTrue(shown.truncated > 0, "the rest is counted, not drawn")
    }

    @Test
    fun aWithheldSideComparesNothing() = runTest(dispatcher) {
        harness.session.manifests.sealing = { _, _ -> ManifestSealing.Refused(ManifestProblem(ManifestProblem.Kind.TOO_MANY_DOCUMENTS)) }
        val viewModel = release()
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))
        val not = assertIs<HelmDiffState.NotCompared>(viewModel.state.value.diff)
        assertEquals(HelmRevisionDiff.Withheld(2, ManifestProblem.Kind.TOO_MANY_DOCUMENTS), not.diff)
    }

    // The reveal

    /** The values held by the open reveal; asserted open. */
    private fun held(viewModel: HelmReleaseViewModel): RevealedHelmValues {
        assertEquals(HelmRevealPhase.Open, viewModel.reveal.phase)
        return assertNotNull(viewModel.reveal.values)
    }

    private fun assertEnded(viewModel: HelmReleaseViewModel, held: RevealedHelmValues, reason: RevealEnd) {
        assertEquals(HelmRevealPhase.Closed, viewModel.reveal.phase)
        assertNull(viewModel.reveal.values, "the screen dropped the values")
        assertEquals(HelmRevealNotice.Ended(reason), viewModel.reveal.notice)
        assertNull(held.text(), "values kept past their end show nothing")
        assertNull(held.notes())
        assertNull(held.defaults())
    }

    @Test
    fun oneVerificationForExactlyTheStorageSecretThenTheValuesNotesAndDefaults() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.showValues()

        val secret = HelmFixtures.entry("web", 3).secret
        assertEquals(
            listOf<ReauthPurpose>(ReauthPurpose.RevealSecretValues(harness.cluster, secret, HelmHarness.STORAGE_UID)),
            harness.prompted,
        )
        val values = held(viewModel)
        assertEquals(VALUES, values.text())
        assertEquals(NOTES, values.notes())
        assertEquals(DEFAULTS, values.defaults())
        assertFalse(viewModel.reveal.notesOpen, "the notes stay collapsed until asked for")
        assertEquals(SecurityEventKind.SECRET_VALUES_SHOWN, harness.securityLog.events.single().kind)
        assertEquals(120, viewModel.reveal.secondsLeft)

        val shown = viewModel.state.value.toString() + viewModel.reveal.toString()
        assertFalse("hunter2" in shown || "s3cret" in shown || "changeme" in shown, "no value in a toString")
        viewModel.onIntent(HelmReleaseIntent.HideValues)
    }

    @Test
    fun hideDropsEveryValueAndShowingAgainAsksAgain() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.showValues()
        val held = held(viewModel)

        viewModel.onIntent(HelmReleaseIntent.HideValues)

        assertEnded(viewModel, held, RevealEnd.HIDDEN)
        viewModel.showValues()
        assertEquals(2, harness.prompted.size, "a new verification")
        viewModel.onIntent(HelmReleaseIntent.HideValues)
    }

    @Test
    fun theLockAndTheBackgroundDropEveryValueAtOnce() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.showValues()
        val held = held(viewModel)

        harness.authority.window.closeAll()

        assertEnded(viewModel, held, RevealEnd.LOCKED_OR_BACKGROUND)
    }

    @Test
    fun theTwoMinutesEndTheReveal() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.showValues()
        val held = held(viewModel)

        harness.time.advanceBy(100.seconds)
        ticks.emit(Unit)
        assertEquals(20, viewModel.reveal.secondsLeft)

        harness.time.advanceBy(20.seconds)
        advanceTimeBy(2.seconds)

        assertEnded(viewModel, held, RevealEnd.TIMED_OUT)
    }

    @Test
    fun anotherRevisionEndsTheReveal() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.showValues()
        val held = held(viewModel)

        viewModel.onIntent(HelmReleaseIntent.SelectRevision(2))

        assertEnded(viewModel, held, RevealEnd.HIDDEN)
    }

    @Test
    fun leavingTheScreenEndsTheReveal() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.showValues()
        val held = held(viewModel)

        ViewModelStore().apply { put("helm", viewModel) }.clear()

        assertNull(held.text(), "the values are wiped when the screen is left")
        assertNull(held.notes())
    }

    @Test
    fun aDrillFromTheReleaseEndsTheReveal() = runTest(dispatcher) {
        // Breach kept out: the values stay live under another screen and are still there, unverified, after Back.
        harness.decoder.owning = { HelmOwner.Flux("flux-system", "web") }
        val viewModel = release()
        viewModel.showValues()
        val held = held(viewModel)

        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.OVERVIEW))
        assertEnded(viewModel, held, RevealEnd.HIDDEN)

        viewModel.showValues()
        val again = held(viewModel)
        harness.navigator.drill(Route.Detail(harness.cluster, ObjectRef(GroupKind.SECRET, "team-a", "other")))
        assertEnded(viewModel, again, RevealEnd.HIDDEN)
        harness.navigator.back()
        assertEquals(HelmRevealPhase.Closed, viewModel.reveal.phase, "Back shows the values closed")
        assertNull(viewModel.reveal.values)
        assertEquals(2, harness.prompted.size, "each reveal had its own verification")
    }

    @Test
    fun theOwnersDetailEndsTheReveal() = runTest(dispatcher) {
        harness.decoder.owning = { HelmOwner.Flux("flux-system", "web") }
        val viewModel = release()
        viewModel.showValues()
        val held = held(viewModel)

        // The owner link sits on the Overview: the tab change ends the reveal before the drill can.
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.OVERVIEW))
        viewModel.onIntent(HelmReleaseIntent.OpenOwner)

        assertEnded(viewModel, held, RevealEnd.HIDDEN)
    }

    @Test
    fun theValuesOpenOnTheirTabOnly() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.onIntent(HelmReleaseIntent.ShowValues)
        assertEquals(HelmRevealPhase.Closed, viewModel.reveal.phase)
        assertTrue(harness.prompted.isEmpty(), "no verification asked off the Values tab")
    }

    @Test
    fun aCancelledOrRejectedVerificationShowsNothing() = runTest(dispatcher) {
        val viewModel = release()
        harness.prompt = ReauthPrompt { Outcome.Failure(KubeFailure.AuthenticationCancelled) }
        viewModel.showValues()
        assertEquals(HelmRevealPhase.Closed, viewModel.reveal.phase)
        assertEquals(HelmRevealNotice.Cancelled, viewModel.reveal.notice)
        assertNull(viewModel.reveal.values)
        assertTrue(harness.securityLog.events.isEmpty(), "nothing shown, nothing logged")
    }

    @Test
    fun aRefusedDecodingOfTheValuesShowsNothing() = runTest(dispatcher) {
        harness.decoder.valuesDecoding = { HelmValuesDecoding.Refused(HelmRefusal.REVEAL_TOO_LARGE) }
        val viewModel = release()
        viewModel.showValues()
        assertEquals(HelmRevealNotice.Refused(HelmRefusal.REVEAL_TOO_LARGE), viewModel.reveal.notice)
        assertNull(viewModel.reveal.values)
    }

    @Test
    fun theNotesAndDefaultsOpenOneByOne() = runTest(dispatcher) {
        val viewModel = release()
        viewModel.showValues()
        viewModel.onIntent(HelmReleaseIntent.ToggleNotes)
        assertTrue(viewModel.reveal.notesOpen)
        assertFalse(viewModel.reveal.defaultsOpen)
        viewModel.onIntent(HelmReleaseIntent.ToggleDefaults)
        assertTrue(viewModel.reveal.defaultsOpen)
        viewModel.onIntent(HelmReleaseIntent.HideValues)
        assertFalse(viewModel.reveal.notesOpen, "a new reveal starts collapsed")
    }

    /** Restored after the process died: the route is there before the cluster list has loaded. */
    @Test
    fun theClusterIsNamedByItsCodeOnceTheListIsThereAndNeverByItsId() = runTest(dispatcher) {
        val saved = harness.clusters.clusters.value
        harness.clusters.clusters.value = emptyMap()
        val viewModel = release()
        assertEquals(null, viewModel.state.value.clusterLabel)
        harness.clusters.clusters.value = saved
        assertEquals("LAB", viewModel.state.value.clusterLabel)
    }

    private companion object {
        const val VALUES = "auth:\n  password: hunter2\n"
        const val NOTES = "Log in with s3cret."
        const val DEFAULTS = "auth:\n  password: changeme\n"
    }
}
