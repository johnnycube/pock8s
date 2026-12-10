package io.github.johnnycube.pock8s.feature.logs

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
import io.github.johnnycube.pock8s.ui.empty.EmptyStateTags
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A log without lines says which case it is, with what helps; a screen reader hears one heading. */
@OptIn(ExperimentalTestApi::class)
class LogsEmptyTest {
    /** Filtered to nothing: Clear the filter empties it. */
    @Test
    fun aFilterThatMatchesNothingOffersToClearIt() = uiTest(compactLight) {
        val intents = mutableListOf<LogsIntent>()
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.filteredEmpty(), onIntent = { intents += it }) } }
        assertReads("No line matches", "Clear it to see every line.")
        onNode(hasText("Clear the filter") and hasClickAction()).performClick()
        assertEquals(LogsIntent.FilterChanged(""), intents.last())
    }

    /** Not loaded yet, and nothing exists: the two say apart whether lines may still come. */
    @Test
    fun noLinesYetAndAnEmptyLogAreToldApart() {
        uiTest(compactLight) {
            setContent { Themed(compactLight) { LogsScreen(LogsFixtures.noLines(), onIntent = {}) } }
            assertReads("No lines yet", "as the container writes them")
        }
        uiTest(compactLight) {
            setContent { Themed(compactLight) { LogsScreen(LogsFixtures.emptyLog(), onIntent = {}) } }
            assertReads("The log ended without lines", "before their logs ended")
        }
        uiTest(compactLight) {
            setContent { Themed(compactLight) { LogsScreen(LogsFixtures.noSources(), onIntent = {}) } }
            assertReads("No pods", "when pods start")
        }
    }

    /** Every source hidden by the user: Sources opens the choice. */
    @Test
    fun everySourceHiddenOffersTheSources() = uiTest(compactLight) {
        val intents = mutableListOf<LogsIntent>()
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.allHidden(), onIntent = { intents += it }) } }
        assertReads("Every source is hidden", "Choose a source")
        onNode(hasText("Sources") and hasClickAction() and hasAnyAncestor(hasTestTag(LOG_EMPTY_TAG))).performClick()
        assertEquals(LogsIntent.OpenSources, intents.last())
    }

    /** Forbidden keeps its own block with the missing permission: never an empty log. */
    @Test
    fun aForbiddenLogIsNoEmptyLog() = uiTest(compactLight) {
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.forbidden(), onIntent = {}) } }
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
