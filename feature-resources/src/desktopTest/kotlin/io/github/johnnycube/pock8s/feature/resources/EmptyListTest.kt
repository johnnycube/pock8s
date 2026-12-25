package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.empty.EmptyStateTags
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The empty list and the pane beside it: nothing exists, filtered to nothing with Clear filters, and no object open,
 * each an empty state a screen reader reads as one heading. Forbidden keeps its own block.
 */
@OptIn(ExperimentalTestApi::class)
class EmptyListTest {
    @Test
    fun anEmptyKindSaysSoAndThatTheListUpdatesByItself() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ListFixtures.Screen(ListFixtures.ready(Fixtures.podTable()), withPane = false) } }
        onNodeWithTag(LIST_EMPTY_TAG).assertExists()
        assertReads("No pods in shop", "The list updates by itself")
    }

    @Test
    fun aFilteredListOffersToClearTheFilters() = uiTest(compactLight) {
        val intents = mutableListOf<ListIntent>()
        val state = ListFixtures.ready(prefs = ListPrefs(text = ListFilter.Text("nothing-matches")))
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }) } }
        assertReads("No pods match the filters", "The filters hide ${state.hiddenByFilter} rows.")
        onNode(hasText("Clear filters") and hasClickAction() and hasAnyAncestor(hasTestTag(LIST_EMPTY_TAG))).performClick()
        assertEquals(ListIntent.ClearFilters, intents.last { it !is ListIntent.HoldOrder })
    }

    @Test
    fun thePaneBesideTheListSaysWhatOpensThere() = uiTest(mediumLight) {
        setContent {
            Themed(mediumLight) {
                // Few enough columns for a table beside the pane.
                val state = ListFixtures.ready(ListFixtures.configMaps, drills = false)
                ResourceListScreen(state, onIntent = {}, selection = null, detailPane = ListFixtures.stubDetail)
            }
        }
        onNodeWithTag(DETAIL_PANE_TAG).assertExists()
        assertReads("No object open", "info icon at the end of a row")
    }

    /** Beside a list with no row there is nothing to open, and the pane says so instead of pointing at the info icon. */
    @Test
    fun besideAnEmptyListThePaneSaysThereIsNothingToOpen() = uiTest(mediumLight) {
        setContent {
            Themed(mediumLight) {
                ResourceListScreen(ListFixtures.ready(Fixtures.podTable()), onIntent = {}, detailPane = ListFixtures.stubDetail)
            }
        }
        val pane = onNode(hasTestTag(EmptyStateTags.TEXT) and hasAnyAncestor(hasTestTag(DETAIL_PLACEHOLDER_TAG)))
        val texts = pane.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertEquals("No object to open", texts.first())
        assertTrue(texts.size == 2 && "none to open" in texts[1], "$texts")
    }

    @Test
    fun aForbiddenListIsNoEmptyList() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ListFixtures.Screen(ListFixtures.forbidden(), withPane = false) } }
        onNodeWithTag(EmptyStateTags.TEXT).assertDoesNotExist()
    }

    private fun SemanticsNodeInteractionsProvider.assertReads(title: String, sentence: String) {
        val config = onNodeWithTag(EmptyStateTags.TEXT).fetchSemanticsNode().config
        val texts = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertEquals(title, texts.first())
        assertTrue(texts.size == 2 && sentence in texts[1], "\"$sentence\" in $texts")
        assertTrue(config.contains(SemanticsProperties.Heading))
    }
}
