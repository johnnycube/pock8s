package io.github.johnnycube.pock8s.ui.speech

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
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
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.milliseconds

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

    /** The answer to a filter: at the end of the typing, when it is there, and not for the screen that opens. */
    @Test
    fun aChangeIsSaidOnceItSettledAndItsAnswerIsThere() = runComposeUiTest {
        var filter by mutableStateOf("")
        var count by mutableStateOf<String?>("8 shown")
        setContent { AnnounceOn(filter, count, settle = 500.milliseconds) }
        mainClock.autoAdvance = false
        fun wait(millis: Long) {
            waitForIdle()
            mainClock.advanceTimeBy(millis)
        }
        wait(1_000)
        assertEquals(emptyList(), said(), "what opens is read from its title")
        filter = "a"
        wait(300)
        filter = "ap"
        count = null
        wait(300)
        assertEquals(emptyList(), said(), "still typed")
        wait(1_000)
        assertEquals(emptyList(), said(), "no answer yet")
        count = "2 shown"
        wait(200)
        assertEquals(listOf("2 shown"), said())
        wait(4_000)
        count = "3 shown"
        wait(1_000)
        assertEquals(emptyList(), said(), "a row that comes by itself")
        filter = "apx"
        count = ""
        wait(1_000)
        count = "1 shown"
        wait(1_000)
        assertEquals(emptyList(), said(), "an empty answer ends the wait")
    }

    /** A screen reader says the control it is on again when its words change. */
    @Test
    fun aControlKeepsItsWordsWhileItIsRead() = runComposeUiTest {
        val place = ReaderPlace()
        var words by mutableStateOf("5 minutes")
        var subject by mutableStateOf(1)
        var heard = ""
        setContent {
            CompositionLocalProvider(LocalReaderPlace provides place) { heard = keptWhileRead("row", words, subject) }
        }
        fun now(change: () -> Unit): String {
            runOnIdle(change)
            waitForIdle()
            return heard
        }
        assertEquals("5 minutes", now { place.at("other") })
        assertEquals("6 minutes", now { words = "6 minutes" })
        assertEquals("6 minutes", now { place.at("row") })
        assertEquals("6 minutes", now { words = "7 minutes" }, "while it is read")
        assertEquals(
            "1 minute",
            now {
                subject = 2
                words = "1 minute"
            },
            "another object",
        )
        assertEquals(
            "2 minutes",
            now {
                words = "2 minutes"
                place.left()
            },
        )
    }

    /** After a restore the loss can come before the name: it is said once, with the name. */
    @Test
    fun theLossOfAClusterIsSaidOnceItsNameIsKnown() = runComposeUiTest {
        var label by mutableStateOf<String?>(null)
        setContent { Column { ConnectionAnnouncer(ClusterId("upc"), label, Connection.LOST) } }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(2_500)
        assertEquals(emptyList(), said())
        label = "UPC"
        mainClock.advanceTimeBy(2_500)
        assertEquals(listOf("Connection to UPC lost. Showing the last known data."), said())
        mainClock.advanceTimeBy(10_000)
        assertEquals(emptyList(), said())
    }

    /** What a screen says in the time that a short break is waited for, and that its sentence is gone after. */
    private fun ComposeUiTest.hears(change: () -> Unit): List<String> {
        runOnIdle(change)
        mainClock.advanceTimeBy(2_500)
        return said().also { mainClock.advanceTimeBy(3_500) }
    }

    /** Regression: a cluster renamed while it was lost was lost a second time, and its old code stayed among the lost. */
    @Test
    fun aClusterRenamedWhileItIsLostIsSaidOnceAndByItsNewCode() = runComposeUiTest {
        var label by mutableStateOf("UPC")
        var connection by mutableStateOf(Connection.LIVE)
        setContent { Column { ConnectionAnnouncer(ClusterId("upc"), label, connection) } }
        mainClock.autoAdvance = false
        assertEquals(listOf("Connection to UPC lost. Showing the last known data."), hears { connection = Connection.LOST })
        assertEquals(emptyList(), hears { label = "NEW" })
        assertEquals(listOf("Connected to NEW again."), hears { connection = Connection.LIVE })
        assertEquals(emptyList(), hears { label = "UPC" })
        assertEquals(listOf("Connection to UPC lost. Showing the last known data."), hears { connection = Connection.LOST })
    }

    /** Codes are not unique: the loss of the second cluster was silent. */
    @Test
    fun twoClustersWithOneCodeAreLostEachForItself() = runComposeUiTest {
        var second by mutableStateOf<Connection?>(null)
        val speech = ConnectionSpeech()
        setContent {
            CompositionLocalProvider(LocalConnectionSpeech provides speech) {
                Column {
                    ConnectionAnnouncer(ClusterId("a"), "LAB", Connection.LOST)
                    ConnectionAnnouncer(ClusterId("b"), "LAB", second)
                }
            }
        }
        mainClock.autoAdvance = false
        val lost = listOf("Connection to LAB lost. Showing the last known data.")
        assertEquals(lost, hears {})
        assertEquals(lost, hears { second = Connection.LOST })
    }

    /** A list and the detail beside it are one cluster: one of them says it. */
    @Test
    fun twoScreensOfOneClusterSayItsLossOnce() = runComposeUiTest {
        val speech = ConnectionSpeech()
        setContent {
            CompositionLocalProvider(LocalConnectionSpeech provides speech) {
                Column { repeat(2) { ConnectionAnnouncer(ClusterId("a"), "LAB", Connection.LOST) } }
            }
        }
        mainClock.autoAdvance = false
        assertEquals(1, hears {}.size)
    }
}
