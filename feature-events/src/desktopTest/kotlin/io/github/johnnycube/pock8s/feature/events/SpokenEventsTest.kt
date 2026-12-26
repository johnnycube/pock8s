package io.github.johnnycube.pock8s.feature.events

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.assertSaysLossAndReturn
import kotlin.test.Test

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
        assertSaysLossAndReturn(live.cluster) { EventsScreen(if (it) lost else live, onIntent = {}) }
    }

    @Test
    fun theTitleOfAFailureIsAHeading() = uiTest(compactLight) {
        setContent { Themed(compactLight) { EventsScreen(EventsFixtures.forbidden(), onIntent = {}) } }
        onNode(hasText("No permission", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
    }
}
