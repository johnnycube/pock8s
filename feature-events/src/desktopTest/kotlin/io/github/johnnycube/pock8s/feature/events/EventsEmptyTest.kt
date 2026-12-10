package io.github.johnnycube.pock8s.feature.events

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
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.ui.empty.EmptyStateTags
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** No events, and no warnings among them: told apart, each an empty state read as one heading. */
@OptIn(ExperimentalTestApi::class)
class EventsEmptyTest {
    @Test
    fun noEventsSaysHowLongTheServerKeepsThem() = uiTest(compactLight) {
        setContent { Themed(compactLight) { EventsScreen(EventsFixtures.ready(emptyList()), onIntent = {}) } }
        assertReads("No events", "about an hour by default")
    }

    @Test
    fun noWarningsOffersToShowAllEvents() = uiTest(compactLight) {
        val intents = mutableListOf<EventsIntent>()
        val normal = EventsHarness.stream.filter { it.type == EventType.NORMAL }
        val state = EventsFixtures.ready(normal, warningsOnly = true)
        setContent { Themed(compactLight) { EventsScreen(state, onIntent = { intents += it }) } }
        assertReads("No warnings", "None of the events is a warning.")
        onNode(hasText("Show all events") and hasClickAction() and hasAnyAncestor(hasTestTag(EVENTS_EMPTY_TAG))).performClick()
        assertEquals(EventsIntent.ToggleWarnings, intents.last())
    }

    private fun SemanticsNodeInteractionsProvider.assertReads(title: String, sentence: String) {
        val config = onNodeWithTag(EmptyStateTags.TEXT).fetchSemanticsNode().config
        val texts = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertEquals(title, texts.first())
        assertTrue(texts.size == 2 && sentence in texts[1], "\"$sentence\" in $texts")
        assertTrue(config.contains(SemanticsProperties.Heading))
    }
}
