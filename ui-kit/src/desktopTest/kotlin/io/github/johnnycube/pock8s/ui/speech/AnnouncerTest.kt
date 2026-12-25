package io.github.johnnycube.pock8s.ui.speech

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** A sentence that a screen reader hears once, and that is then no longer on the screen. */
@OptIn(ExperimentalTestApi::class)
class AnnouncerTest {
    private val announcer = Announcer()
    private var hosted by mutableStateOf(true)

    private fun ComposeUiTest.show() {
        setContent {
            Column {
                if (hosted) AnnouncerHost(announcer)
                Text("beside")
            }
        }
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.say(sentence: String) {
        runOnIdle { announcer.say(sentence) }
        mainClock.advanceTimeBy(500)
    }

    private fun ComposeUiTest.said(): List<String> = onAllNodesWithTag(ANNOUNCEMENT_TAG).fetchSemanticsNodes()
        .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    @Test
    fun aSentenceIsSaidPolitelyAndGoesAfterThreeSeconds() = runComposeUiTest {
        show()
        assertEquals(emptyList(), said())
        say("Refreshed")
        assertEquals(listOf("Refreshed"), said())
        assertEquals(
            LiveRegionMode.Polite,
            onNodeWithTag(ANNOUNCEMENT_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
        )
        mainClock.advanceTimeBy(2_000)
        assertEquals(listOf("Refreshed"), said())
        mainClock.advanceTimeBy(1_000)
        assertEquals(emptyList(), said())
    }

    /** A screen reader says what is new and nothing of what stays, so the same words need a node of their own. */
    @Test
    fun theSameWordsAreSaidAgain() = runComposeUiTest {
        show()
        say("Refreshed")
        val first = onNodeWithTag(ANNOUNCEMENT_TAG).fetchSemanticsNode().id
        say("Refreshed")
        assertNotEquals(first, onNodeWithTag(ANNOUNCEMENT_TAG).fetchSemanticsNode().id)
        // Its own three seconds, not the rest of the first one's.
        mainClock.advanceTimeBy(2_200)
        assertEquals(listOf("Refreshed"), said())
        mainClock.advanceTimeBy(1_000)
        assertEquals(emptyList(), said())
    }

    /** For what a sheet covers: the sentence would come back when the sheet closes. */
    @Test
    fun aHushedSentenceIsGoneAndTheNextOneIsSaid() = runComposeUiTest {
        show()
        say("Refreshed")
        runOnIdle { announcer.hush() }
        mainClock.advanceTimeBy(100)
        assertEquals(emptyList(), said())
        say("Refreshed again")
        assertEquals(listOf("Refreshed again"), said())
    }

    @Test
    fun aSentenceMovesNothing() = runComposeUiTest {
        show()
        val before = onNodeWithText("beside").fetchSemanticsNode().boundsInRoot
        say("Refreshed")
        assertEquals(before, onNodeWithText("beside").fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun aSentenceDoesNotComeAgainWithTheNextHost() = runComposeUiTest {
        show()
        say("Refreshed")
        runOnIdle { hosted = false }
        mainClock.advanceTimeBy(100)
        runOnIdle { hosted = true }
        mainClock.advanceTimeBy(100)
        assertEquals(emptyList(), said())
    }
}
