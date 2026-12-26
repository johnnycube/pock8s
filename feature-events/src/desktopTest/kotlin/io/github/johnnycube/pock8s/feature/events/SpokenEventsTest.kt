package io.github.johnnycube.pock8s.feature.events

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.announcements
import io.github.johnnycube.pock8s.ui.testing.assertSaysLossAndReturn
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/** What a screen reader hears of the events: ages and counts in words, titles as headings, a state said once. */
@OptIn(ExperimentalTestApi::class)
class SpokenEventsTest {
    @Test
    fun aRowSaysItsAgeAndItsCountInWords() {
        val state = EventsFixtures.ready(EventsHarness.stream.take(1), grouped = false)
        for (variant in listOf(compactLight, expandedLight)) {
            uiTest(variant) {
                setContent { Themed(variant) { EventsScreen(state, onIntent = {}) } }
                onNodeWithTag(eventRowTag(state.rows.single().key))
                    .assert(hasContentDescription("20 seconds ago"))
                    .assert(hasContentDescription("12 times"))
                onNodeWithText("20s ago").assertExists()
            }
        }
    }

    @Test
    fun theTimeWithoutAnAnswerIsSpokenInWords() = uiTest(compactLight) {
        setContent { Themed(compactLight) { EventsScreen(EventsFixtures.unreachable(), onIntent = {}) } }
        onNode(hasContentDescription("Unreachable for 4 minutes.", substring = true)).assertExists()
    }

    @Test
    fun theLossOfTheClusterAndItsReturnAreSaid() {
        val live = EventsFixtures.ready()
        val lost = EventsFixtures.unreachable().copy(cluster = live.cluster)
        assertSaysLossAndReturn(checkNotNull(live.cluster)) { EventsScreen(if (it) lost else live, onIntent = {}) }
    }

    @Test
    fun theTitleOfAFailureIsAHeading() = uiTest(compactLight) {
        setContent { Themed(compactLight) { EventsScreen(EventsFixtures.forbidden(), onIntent = {}) } }
        onNode(hasText("No permission", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
    }

    /** The rows change below the chip that a screen reader is on. */
    @Test
    fun whatAFilterLeavesIsSaidOnce() = uiTest(compactLight) {
        var shown by mutableStateOf(EventsFixtures.ready())
        setContent { Themed(compactLight) { EventsScreen(shown, onIntent = {}) } }
        readerSettles()
        assertEquals(emptyList(), announcements(), "a list that opens")
        shown = EventsFixtures.ready(warningsOnly = true)
        mainClock.advanceTimeBy(200)
        assertEquals(listOf("${shown.rows.size} lines"), announcements())
        repeat(5) { readerSettles() }
        shown = shown.copy(now = shown.now + 5.minutes)
        readerSettles()
        assertEquals(emptyList(), announcements(), "once")
    }

    @Test
    fun aListThatMayNotOrCouldNotBeReadIsSaidOnce() {
        for ((next, said) in listOf(
            EventsFixtures.forbidden() to "No permission to list events",
            EventsFixtures.failed() to "Could not load events",
        )) {
            uiTest(compactLight) {
                var shown by mutableStateOf(EventsFixtures.ready())
                setContent { Themed(compactLight) { EventsScreen(shown, onIntent = {}) } }
                readerSettles()
                shown = next
                mainClock.advanceTimeBy(200)
                assertEquals(listOf(said), announcements())
                repeat(5) { readerSettles() }
                assertEquals(emptyList(), announcements(), "once")
            }
        }
    }

    /** The word of the type was a stop of its own in each row of the table. */
    @Test
    fun aRowOfTheTableIsOneStop() = uiTest(expandedLight) {
        val state = EventsFixtures.ready(EventsHarness.stream.take(1), grouped = false)
        setContent { Themed(expandedLight) { EventsScreen(state, onIntent = {}) } }
        val row = hasAnyAncestor(hasTestTag(eventRowTag(state.rows.single().key)))
        onNode(row and hasText("Warning")).assertDoesNotExist()
        onNodeWithTag(eventRowTag(state.rows.single().key)).assert(hasText("Warning"))
    }
}
