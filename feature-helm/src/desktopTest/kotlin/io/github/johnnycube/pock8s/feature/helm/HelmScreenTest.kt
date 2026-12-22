package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
                HelmReleaseScreen(HelmScreens.state(HelmTab.OVERVIEW), onIntent = { intents += it }, onCopy = { copied += it })
            }
        }
        onNodeWithTag(HELM_RELEASE_TAG).assertIsDisplayed()
        onNodeWithText("Flux HelmRelease flux-system/grafana").performClick()
        onNodeWithTag(HELM_ROLLBACK_TAG).performClick()
        onNodeWithTag(helmTabTag(HelmTab.DIFF)).performClick()

        assertEquals(listOf(HelmReleaseIntent.OpenOwner, HelmReleaseIntent.SelectTab(HelmTab.DIFF)), intents)
        assertEquals(listOf("helm rollback 'grafana' 7 --namespace 'monitoring'"), copied, "the command, quoted; nothing is sent")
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
}
