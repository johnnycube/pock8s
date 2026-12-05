package io.github.johnnycube.pock8s.feature.events

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class EventsScreenTest {
    @Test
    fun rowsAndChipsSendIntents() = uiTest(compactLight) {
        val intents = mutableListOf<EventsIntent>()
        val state = EventsFixtures.ready()
        setContent { Themed(compactLight) { EventsScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(eventRowTag(state.rows.first().key)).performClick()
        onNodeWithText("Warnings (3)").performClick()
        onNodeWithText("Grouped").performClick()

        assertEquals(
            listOf(EventsIntent.OpenInvolved(EventsHarness.pod), EventsIntent.ToggleWarnings, EventsIntent.ToggleGrouped),
            intents,
        )
    }

    /** A live update above the viewport keeps what the user reads in place: rows are keyed. */
    @Test
    fun liveUpdatesKeepTheScrollPosition() = uiTest(compactLight) {
        val events = EventsHarness.many(300)
        var state by mutableStateOf(EventsFixtures.ready(events, grouped = false))
        setContent { Themed(compactLight) { EventsScreen(state, onIntent = {}, listState = rememberLazyListState()) } }
        onNodeWithTag(EVENTS_LIST_TAG).performScrollToIndex(120)
        val reading = state.rows[120].key

        state = EventsFixtures.ready(
            listOf(Fixtures.event("OOMKilling", EventsHarness.otherPod, EventType.WARNING, key = "new")) + events,
            grouped = false,
        )
        waitForIdle()

        onNodeWithTag(eventRowTag(reading)).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(eventRowTag("new")).fetchSemanticsNodes().size, "the new event is above, off screen")
    }

    @Test
    fun scrollSurvivesRecreation() = uiTest(mediumLight) {
        val restoration = RecreationTester(this)
        val state = EventsFixtures.ready(EventsHarness.many(300), grouped = false)
        restoration.setContent { Themed(mediumLight) { EventsScreen(state, onIntent = {}, listState = rememberLazyListState()) } }
        onNodeWithTag(EVENTS_LIST_TAG).performScrollToIndex(200)

        restoration.recreate()

        onNodeWithTag(eventRowTag(state.rows[200].key)).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(eventRowTag(state.rows[0].key)).fetchSemanticsNodes().size)
    }

    @Test
    fun expandedShowsATable() = uiTest(expandedLight) {
        setContent { Themed(expandedLight) { EventsScreen(EventsFixtures.ready(), onIntent = {}) } }
        onNode(hasText("Last seen")).assertIsDisplayed()
        onNode(hasText("Readiness probe failed", substring = true)).assertIsDisplayed()
    }
}
