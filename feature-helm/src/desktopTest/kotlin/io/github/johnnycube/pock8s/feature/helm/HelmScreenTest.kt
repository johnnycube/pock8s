package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val NO_OLDER = "No older revision to compare with."

@OptIn(ExperimentalTestApi::class)
class HelmScreenTest {
    @Test
    fun aRowOpensItsReleaseAndRefreshAsksAgain() = uiTest(compactLight) {
        val intents = mutableListOf<HelmListIntent>()
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.list(), onIntent = { intents += it }) } }

        onNodeWithTag(helmRowTag("monitoring", "grafana")).performClick()
        onNodeWithTag(HELM_REFRESH_TAG).performClick()

        assertEquals(
            listOf(HelmListIntent.Open("monitoring", "grafana"), HelmListIntent.Refresh),
            intents.filter { it !is HelmListIntent.RowShown && it !is HelmListIntent.RowHidden },
        )
    }

    @Test
    fun theListShowsNoChartUntilTheUserAsks() = uiTest(compactLight) {
        val intents = mutableListOf<HelmListIntent>()
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.labelsOnlyList(), onIntent = { intents += it }) } }

        assertEquals(0, onAllNodesWithText("reading the chart").fetchSemanticsNodes().size, "no chart cell before the tap")
        assertTrue(HelmListIntent.ShowCharts !in intents)
        onNodeWithTag(HELM_SHOW_CHARTS_TAG).performClick()
        assertEquals(listOf<HelmListIntent>(HelmListIntent.ShowCharts), intents.filterIsInstance<HelmListIntent.ShowCharts>())
    }

    @Test
    fun eachRowDrawnAsksForItsChartAndShowsIt() = uiTest(compactLight) {
        val intents = mutableListOf<HelmListIntent>()
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.list(), onIntent = { intents += it }) } }

        assertTrue(HelmListIntent.RowShown(HelmRowKey("monitoring", "grafana", 7)) in intents)
        onNodeWithText("grafana-8.5.2 · app 11.3.0").assertIsDisplayed()
        onNodeWithText("chart not read").assertIsDisplayed()
        onNodeWithText("reading the chart").assertIsDisplayed()
    }

    @Test
    fun theListSaysWhatItCouldNotReadAndWhereItMayBeIncomplete() = uiTest(compactLight) {
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.list(), onIntent = {}) } }
        onNodeWithText("may be incomplete").assertIsDisplayed()
        onNodeWithTag(HELM_LIST_TAG).performScrollToNode(hasText("1 storage Secret could not be read as a revision"))
        onNodeWithText("1 storage Secret could not be read as a revision").assertIsDisplayed()
        onNodeWithText("More than 500 storage Secrets", substring = true).assertIsDisplayed()
    }

    @Test
    fun aDeniedListSaysWhatIsMissingAndCopiesTheCheck() = uiTest(compactLight) {
        val copied = mutableListOf<String>()
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.forbiddenList(), onIntent = {}, onCopy = { copied += it }) } }
        onNodeWithText("No permission to list Helm releases").assertIsDisplayed()
        onNodeWithText("list on secrets in namespace team-a", substring = true).assertIsDisplayed()
        onNodeWithTag(HELM_COPY_CAN_I_TAG).performClick()
        assertEquals(1, copied.size)
        assertTrue(copied.single().startsWith("kubectl auth can-i list secrets"), copied.single())
    }

    @Test
    fun theTabsAndTheRollbackCopySendIntents() = uiTest(mediumLight) {
        val intents = mutableListOf<HelmReleaseIntent>()
        val copied = mutableListOf<String>()
        setContent {
            Themed(mediumLight) {
                HelmReleaseScreen(HelmScreens.earlier(), onIntent = { intents += it }, onCopy = { copied += it })
            }
        }
        onNodeWithTag(HELM_RELEASE_TAG).assertIsDisplayed()
        onNodeWithText("Flux HelmRelease flux-system/grafana").performClick()
        onNodeWithTag(HELM_ROLLBACK_TAG).performClick()
        onNodeWithTag(helmTabTag(HelmTab.DIFF)).performClick()

        assertEquals(listOf(HelmReleaseIntent.OpenOwner, HelmReleaseIntent.SelectTab(HelmTab.DIFF)), intents)
        assertEquals(listOf("helm rollback 'grafana' 6 --namespace 'monitoring'"), copied, "the command, quoted; nothing is sent")
    }

    /** To the newest revision there is nothing to roll back. While the history is not known, any may be an earlier one. */
    @Test
    fun theNewestRevisionOffersNoRollbackCommand() {
        val newest = HelmScreens.state(HelmTab.OVERVIEW)
        for ((state, offered) in listOf(newest to false, newest.copy(history = HelmHistoryState.Loading) to true)) {
            uiTest(mediumLight) {
                setContent { Themed(mediumLight) { HelmReleaseScreen(state, onIntent = {}) } }
                onNodeWithTag(HELM_ROLLBACK_TAG).run { if (offered) assertExists() else assertDoesNotExist() }
                onNodeWithText("Roll back to this revision").assertDoesNotExist()
            }
        }
    }

    @Test
    fun theDiffComparesWithAnyOlderRevision() = uiTest(compactLight) {
        val intents = mutableListOf<HelmReleaseIntent>()
        setContent { Themed(compactLight) { HelmReleaseScreen(HelmScreens.diff(), onIntent = { intents += it }) } }
        onNodeWithText("Revision 7 compared with").assertIsDisplayed()
        onNodeWithTag(HELM_COMPARE_TAG).performClick()
        onNodeWithTag(helmCompareTag(4)).performClick()
        assertEquals(listOf<HelmReleaseIntent>(HelmReleaseIntent.CompareWith(4)), intents)
    }

    /** A refresh without a network took the diff away and said that there is no older revision, which is untrue. */
    @Test
    fun aRefreshThatFailsOnTheDiffSaysSoAndRetryBringsTheDiffBack() = uiTest(compactLight) {
        val harness = HelmHarness().apply { release(3) }
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val viewModel = harness.releaseViewModel(Dispatchers.Unconfined, scope)
        viewModel.onIntent(HelmReleaseIntent.SelectTab(HelmTab.DIFF))
        viewModel.onIntent(HelmReleaseIntent.CompareWith(1))
        setContent {
            val state by viewModel.state.collectAsState()
            Themed(compactLight) { HelmReleaseScreen(state, viewModel::onIntent) }
        }
        onNodeWithText("Revision 3 compared with").assertIsDisplayed()

        harness.storage.failure = KubeFailure.Unreachable("down")
        onNodeWithTag(HELM_RELEASE_REFRESH_TAG).performClick()
        waitForIdle()
        assertEquals(0, onAllNodesWithText(NO_OLDER).fetchSemanticsNodes().size, "revisions 1 and 2 are older")
        onNodeWithText("The release could not be read").assertIsDisplayed()

        harness.storage.failure = null
        onNodeWithText("Retry").performClick()
        waitForIdle()
        assertEquals(1 to 3, assertIs<HelmDiffState.Shown>(viewModel.state.value.diff).diff.let { it.from to it.to }, "the same pair")
        onNodeWithText("Revision 3 compared with").assertIsDisplayed()
        scope.cancel()
    }

    /** "No older revision" is an answer: it needs the history, and is not said while that or the revision is still read. */
    @Test
    fun theDiffClaimsNoOlderRevisionOnlyOnceTheHistoryIsKnown() = uiTest(compactLight) {
        val oldest = HelmScreens.state(HelmTab.DIFF)
        var state by mutableStateOf(oldest)
        setContent { Themed(compactLight) { HelmReleaseScreen(state, onIntent = {}) } }
        onNodeWithText(NO_OLDER).assertIsDisplayed()

        val unknown = listOf(
            oldest.copy(history = HelmHistoryState.Loading, read = HelmReadState.Loading),
            oldest.copy(read = HelmReadState.Loading),
            oldest.copy(history = HelmHistoryState.Failed(KubeFailure.Unreachable("down"))),
        )
        unknown.forEach {
            state = it
            waitForIdle()
            assertEquals(0, onAllNodesWithText(NO_OLDER).fetchSemanticsNodes().size, "${it.history::class} ${it.read::class}")
        }
        onNodeWithText("The release could not be read").assertIsDisplayed()
    }

    @Test
    fun aWithheldManifestSaysWhyInWords() = uiTest(compactLight) {
        setContent { Themed(compactLight) { HelmReleaseScreen(HelmScreens.withheld(), onIntent = {}) } }
        onNodeWithTag(HELM_WITHHELD_TAG).assertIsDisplayed()
        onNodeWithText("larger than 512 KiB", substring = true).assertIsDisplayed()
    }

    @Test
    fun theManifestShowsSealedValuesAsChipsNeverTheirTokens() = uiTest(compactLight) {
        setContent { Themed(compactLight) { HelmReleaseScreen(HelmScreens.state(HelmTab.MANIFEST), onIntent = {}) } }
        onNodeWithText("2 values of Secrets are sealed", substring = true).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("masked:", substring = true).fetchSemanticsNodes().size, "no token as text")
        assertTrue(onAllNodesWithText("sealed", substring = true).fetchSemanticsNodes().size >= 2)
    }

    @Test
    fun theValuesShowOnlyWhileTheRevealIsOpenAndTheNotesStayCollapsed() = uiTest(compactLight) {
        val intents = mutableListOf<HelmReleaseIntent>()
        var state by mutableStateOf(HelmScreens.state(HelmTab.VALUES))
        setContent { Themed(compactLight) { HelmReleaseScreen(state, onIntent = { intents += it }) } }

        assertEquals(0, onAllNodesWithText("FAKE-test-password", substring = true).fetchSemanticsNodes().size)
        onNodeWithTag(HELM_SHOW_VALUES_TAG).performClick()
        assertEquals(listOf<HelmReleaseIntent>(HelmReleaseIntent.ShowValues), intents)

        state = HelmScreens.revealed(notesOpen = false)
        waitForIdle()
        onNodeWithText("FAKE-test-password", substring = true).assertIsDisplayed()
        assertEquals(
            0,
            onAllNodesWithText("Get your 'admin' user password", substring = true).fetchSemanticsNodes().size,
            "notes collapsed",
        )
        onNodeWithText("Hidden in 1:35").assertIsDisplayed()

        // The reveal ended, as the session reports it: the screen draws none of the values.
        state = state.copy(reveal = HelmRevealModel(notice = HelmRevealNotice.Ended(RevealEnd.HIDDEN)))
        waitForIdle()
        assertEquals(0, onAllNodesWithText("FAKE-test-password", substring = true).fetchSemanticsNodes().size)
        onNodeWithText("Values hidden.").assertIsDisplayed()
    }

    /** A diff at the cap: the page draws the lines in view, and a line far to the right is reached with the others in step. */
    @Test
    fun aLongDiffDrawsOnlyWhatIsInView() = uiTest(compactLight) {
        val lines = (0 until 3_000).map { DiffLine.Added(it, "key$it: " + (if (it % 7 == 0) "wide ".repeat(40) else "x")) }
        val shown = HelmDiffState.Shown.of(HelmRevisionDiff.Shown(6, 7, lines, truncated = 4, sealedValues = 0))
        var view by mutableStateOf(HelmDiffView.UNIFIED)
        setContent { Themed(compactLight) { HelmReleaseScreen(HelmScreens.diff().copy(diff = shown, diffView = view), onIntent = {}) } }
        val row = hasContentDescription("Added, line", substring = true)
        for (each in HelmDiffView.entries) {
            view = each
            waitForIdle()
            assertTrue(onAllNodes(row).fetchSemanticsNodes().size in 1..100, "$each")
        }
        view = HelmDiffView.UNIFIED
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("4 more lines", substring = true))
        onNodeWithText("4 more lines", substring = true).assertIsDisplayed()
    }

    @Test
    fun theDiffsLinesMoveSidewaysTogether() = uiTest(compactLight) {
        val lines = listOf("narrow", "wide ".repeat(60), "narrow too").mapIndexed { index, text -> DiffLine.Added(index, text) }
        val shown = HelmDiffState.Shown.of(HelmRevisionDiff.Shown(6, 7, lines, truncated = 0, sealedValues = 0))
        setContent { Themed(compactLight) { HelmReleaseScreen(HelmScreens.diff().copy(diff = shown), onIntent = {}) } }
        fun left(line: Int) = onNode(hasContentDescription("Added, line $line:", substring = true)).getUnclippedBoundsInRoot().left
        val start = left(1)
        onNode(hasContentDescription("Added, line 1:", substring = true)).performTouchInput { swipeLeft(startX = 60f, endX = 5f) }
        waitForIdle()
        assertTrue(left(1) < start, "the narrow line moved")
        assertEquals(left(1), left(2))
        assertEquals(left(1), left(3))
    }

    /** As a Secret's shown value: read by TalkBack when the user moves to it, kept from services that only claim to help. */
    @Test
    fun shownValuesAreMarkedAsSensitive() = uiTest(compactLight) {
        val revealed = HelmScreens.revealed(notesOpen = true).let { it.copy(reveal = it.reveal.copy(defaultsOpen = true)) }
        setContent { Themed(compactLight) { HelmReleaseScreen(revealed, onIntent = {}) } }
        listOf("adminPassword: FAKE-test-password", "Get your 'admin' user password", "adminUser: admin").forEach { text ->
            onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text, substring = true))
            val config = onNodeWithText(text, substring = true).fetchSemanticsNode().config
            assertTrue(SemanticsProperties.Password in config, text)
            assertEquals(true, config.getOrNull(SemanticsProperties.IsSensitiveData), text)
        }
    }

    @Test
    fun aServersMessageAboutTheValuesIsDrawnAsUntrustedText() = uiTest(compactLight) {
        val failure = KubeFailure.Server(500, "no\u202Eway" + "x".repeat(100_000))
        val state = HelmScreens.state(HelmTab.VALUES).copy(reveal = HelmRevealModel(notice = HelmRevealNotice.Failed(failure)))
        setContent { Themed(compactLight) { HelmReleaseScreen(state, onIntent = {}) } }
        val config = onNodeWithText("no‹U+202E›way", substring = true).fetchSemanticsNode().config
        assertTrue(config[SemanticsProperties.Text].joinToString().length < 5_000)
        assertTrue(SemanticsProperties.LiveRegion in config, "still announced")
    }

    /** At 400 dp the fifth tab lies past the edge: the one shown is brought into view, also when History chose it. */
    @Test
    fun theSelectedTabIsInView() = uiTest(compactLight) {
        var tab by mutableStateOf(HelmTab.DIFF)
        setContent { Themed(compactLight) { HelmReleaseScreen(HelmScreens.diff().copy(tab = tab), onIntent = {}) } }
        fun inView(of: HelmTab) {
            val bounds = onNodeWithTag(helmTabTag(of)).fetchSemanticsNode()
            assertEquals(bounds.size.width.toFloat(), bounds.boundsInRoot.width, 1f, "$of is cut")
        }
        inView(HelmTab.DIFF)
        tab = HelmTab.OVERVIEW
        waitForIdle()
        inView(HelmTab.OVERVIEW)
        tab = HelmTab.DIFF
        waitForIdle()
        inView(HelmTab.DIFF)
    }

    /** Both screens read once: from a minute on they say how old that is, and nothing below moves when the line comes. */
    @Test
    fun theScreensSayHowOldTheirAnswersAre() = uiTest(compactLight) {
        var list by mutableStateOf(HelmScreens.list().copy(answeredAt = HelmScreens.now - 59.seconds))
        var release by mutableStateOf(HelmScreens.state(HelmTab.OVERVIEW).copy(readAt = HelmScreens.now - 59.seconds))
        var showList by mutableStateOf(true)
        setContent {
            Themed(compactLight) { if (showList) HelmListScreen(list, onIntent = {}) else HelmReleaseScreen(release, onIntent = {}) }
        }
        val listTop = onNodeWithTag(HELM_LIST_TAG).getUnclippedBoundsInRoot().top
        onNodeWithTag(HELM_ANSWERS_AGE_TAG).assertDoesNotExist()
        list = list.copy(answeredAt = HelmScreens.now - 12.minutes)
        waitForIdle()
        onNodeWithTag(HELM_ANSWERS_AGE_TAG).assertIsDisplayed().assertTextEquals("Answers from 12m ago")
        assertEquals(listTop, onNodeWithTag(HELM_LIST_TAG).getUnclippedBoundsInRoot().top)
        assertTrue(SemanticsProperties.LiveRegion !in onNodeWithTag(HELM_ANSWERS_AGE_TAG).fetchSemanticsNode().config, "no news")

        showList = false
        waitForIdle()
        val tabTop = onNodeWithTag(helmTabTag(HelmTab.OVERVIEW)).getUnclippedBoundsInRoot().top
        onNodeWithTag(HELM_ANSWERS_AGE_TAG).assertDoesNotExist()
        release = release.copy(readAt = HelmScreens.now - 3.hours)
        waitForIdle()
        onNodeWithTag(HELM_ANSWERS_AGE_TAG).assertIsDisplayed().assertTextEquals("Answers from 3h ago")
        assertEquals(tabTop, onNodeWithTag(helmTabTag(HelmTab.OVERVIEW)).getUnclippedBoundsInRoot().top)
        // The history has an age of its own.
        release = release.copy(tab = HelmTab.HISTORY, historyAt = HelmScreens.now - 26.hours)
        waitForIdle()
        onNodeWithTag(HELM_ANSWERS_AGE_TAG).assertTextEquals("Answers from 1d ago")
    }

    /** The page tells its age, so it can be read again without leaving it, on every tab; not while it reads. */
    @Test
    fun aReleaseIsReadAgainByRefresh() = uiTest(compactLight) {
        val intents = mutableListOf<HelmReleaseIntent>()
        var state by mutableStateOf(HelmScreens.state(HelmTab.OVERVIEW))
        setContent { Themed(compactLight) { HelmReleaseScreen(state, onIntent = { intents += it }) } }
        for (tab in HelmTab.entries) {
            state = HelmScreens.state(tab)
            waitForIdle()
            onNodeWithText("Refresh").assertIsDisplayed().performClick()
        }
        assertEquals(HelmTab.entries.map<HelmTab, HelmReleaseIntent> { HelmReleaseIntent.Retry }, intents)
        state = state.copy(read = HelmReadState.Loading)
        waitForIdle()
        onNodeWithText("Refresh").performClick()
        assertEquals(HelmTab.entries.size, intents.size, "one read at a time")
    }

    /** One revision twice in the history, as only a faulty or hostile server gives it: two rows, no crash. */
    @Test
    fun aRevisionGivenTwiceDoesNotCrashTheHistory() = uiTest(compactLight) {
        val twice = HelmHistoryState.Ready(listOf(HelmScreens.history.first()) + HelmScreens.history, unreadable = 0, more = false)
        setContent { Themed(compactLight) { HelmReleaseScreen(HelmScreens.state(HelmTab.HISTORY).copy(history = twice), onIntent = {}) } }
        assertEquals(2, onAllNodesWithTag(helmRevisionTag(7)).fetchSemanticsNodes().size)
    }

    @Test
    fun theTabSurvivesRecreation() = uiTest(compactLight) {
        val restoration = RecreationTester(this)
        restoration.setContent {
            Themed(compactLight) {
                var tab by rememberSaveable { mutableStateOf(HelmTab.OVERVIEW) }
                HelmReleaseScreen(HelmScreens.state(tab), onIntent = { if (it is HelmReleaseIntent.SelectTab) tab = it.tab })
            }
        }
        onNodeWithTag(helmTabTag(HelmTab.HISTORY)).performClick()
        onNodeWithTag(helmRevisionTag(6)).assertIsDisplayed()

        restoration.recreate()

        onNodeWithTag(helmRevisionTag(6)).assertIsDisplayed()
    }

    /** Regression: most releases say nothing of it, and the overview read "Applied with: none". */
    @Test
    fun howAReleaseWasAppliedIsSaidOnlyWhenItSaysSo() = uiTest(compactLight) {
        var method by mutableStateOf<String?>("client-side apply")
        setContent {
            Themed(compactLight) {
                HelmReleaseScreen(HelmScreens.state(HelmTab.OVERVIEW, HelmScreens.release().copy(applyMethod = method)), onIntent = {})
            }
        }
        onNodeWithText("Applied with", substring = true).assertExists()
        method = null
        waitForIdle()
        onNodeWithText("Applied with", substring = true).assertDoesNotExist()
    }
}
