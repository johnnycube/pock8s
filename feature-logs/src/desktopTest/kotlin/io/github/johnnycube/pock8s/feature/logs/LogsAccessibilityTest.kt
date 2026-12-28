package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogPhase
import io.github.johnnycube.pock8s.ui.layout.LocalLargeRows
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.assertOnlyTheSheetIsInReach
import io.github.johnnycube.pock8s.ui.testing.assertTouchTargets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The log with a screen reader: named controls, a refusal whose title is a heading, and what is said of a stopped source. */
@OptIn(ExperimentalTestApi::class)
class LogsAccessibilityTest {
    /** The placeholder goes with the first letter; the name does not. */
    @Test
    fun theFilterKeepsItsNameWhileItHoldsText() = uiTest(compactLight) {
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.filtered(), onIntent = {}) } }
        onNodeWithTag(LOG_FILTER_TAG).assert(hasContentDescription("Filter lines"))
    }

    /** Two lines are two targets; with large rows each is a whole one. */
    @Test
    fun aLogLineIsAtLeastTwentyFourHighAndFortyEightWithLargeRows() {
        for ((large, height) in listOf(false to 24.dp, true to 48.dp)) {
            uiTest(compactLight) {
                setContent {
                    Themed(compactLight) {
                        CompositionLocalProvider(LocalLargeRows provides large) { LogsScreen(LogsFixtures.lines(), onIntent = {}) }
                    }
                }
                val lines =
                    onAllNodes(SemanticsMatcher("a line") { it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith(LINE) })
                val heights = lines.fetchSemanticsNodes().indices.map { lines[it].getUnclippedBoundsInRoot().height }
                assertTrue(heights.isNotEmpty() && heights.all { it >= height }, "large $large: $heights")
            }
        }
    }

    /** A line half under the toolbar reaches past its edge for Android; the toolbar's buttons keep their whole frame. */
    @Test
    fun aLineHalfUnderTheToolbarTakesNothingFromItsButtons() = ScreenshotSize.entries.forEach { size ->
        // Unwrapped, so that a line is lower than a finger needs and does reach out.
        val state = LogsFixtures.single().copy(wrap = false, following = false)
        val under = LazyListState(firstVisibleItemIndex = 5, firstVisibleItemScrollOffset = 12)
        ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), height = 500, content = {
            LogsScreen(state, onIntent = {}, listState = under)
        }) {
            assertEquals(5 to 12, under.firstVisibleItemIndex to under.firstVisibleItemScrollOffset, "$size: a line is cut at the top")
            assertTouchTargets()
        }
    }

    /** The first chip of the toolbar says what it does and changes to a pause and back. */
    @Test
    fun theFollowChipPausesAndFollows() = uiTest(compactLight) {
        var state by mutableStateOf(LogsFixtures.lines())
        val intents = mutableListOf<LogsIntent>()
        setContent { Themed(compactLight) { LogsScreen(state, onIntent = { intents += it }) } }
        val chip = onNodeWithTag(FOLLOW_CHIP_TAG)
        chip.assert(hasContentDescription("Follow: keep the newest line in view")).assertIsSelected().performClick()
        state = state.copy(following = false)
        waitForIdle()
        chip.assertIsNotSelected().performClick()
        assertEquals<List<LogsIntent>>(listOf(LogsIntent.Pause, LogsIntent.Follow), intents)
    }

    /** What is announced while [after] takes the place of [before], one entry per announcement. */
    private fun said(before: LogsScreenState, vararg after: LogsScreenState): List<String> {
        val said = mutableListOf<String>()
        uiTest(compactLight) {
            mainClock.autoAdvance = false
            var state by mutableStateOf(before)
            setContent { Themed(compactLight) { LogsScreen(state, onIntent = {}) } }
            mainClock.advanceTimeBy(100)
            (listOf(before) + after).forEach { next ->
                state = next
                mainClock.advanceTimeBy(100)
                onAllNodesWithTag(ANNOUNCEMENT_TAG).fetchSemanticsNodes().forEach { node ->
                    said += node.config[SemanticsProperties.ContentDescription].single()
                }
                // It goes by itself.
                mainClock.advanceTimeBy(3_100)
            }
        }
        return said
    }

    /** The app's words and the source's name, never the server's reason, which the banner shows. */
    @Test
    fun aStoppedSourceIsSaidOnceWithoutItsReason() {
        val stopped = LogsFixtures.stopped()
        val label = stopped.failed.single().label
        assertEquals(listOf("$label stopped."), said(LogsFixtures.lines(), stopped, stopped.copy(newLines = 1)))
    }

    /** A container without a previous log is no failure, and is said once like one, beside the lines of the others. */
    @Test
    fun aSourceWithoutAPreviousLogIsSaidOnce() {
        val beside = LogsFixtures.noPreviousBesideLines()
        val label = beside.withoutPrevious.single().label
        assertEquals(
            listOf("No previous log of $label: it has not restarted, or its node no longer has the old container."),
            said(LogsFixtures.lines(), beside, beside.copy(newLines = 1)),
        )
    }

    @Test
    fun moreStoppedSourcesAreCounted() {
        val one = LogsFixtures.stopped()
        val failure = one.failed.single().failure
        val two = one.copy(
            sources = one.sources.map {
                if (it.source == LogsFixtures.c) it.copy(condition = SourceCondition.FAILED, failure = failure) else it
            },
        )
        val label = one.failed.single().label
        // One that comes back is no news of a stop.
        assertEquals(listOf("$label stopped.", "$label and 1 more stopped."), said(LogsFixtures.lines(), one, two, one))
    }

    /** A pod's name is the cluster's: a character that turns the direction of the text is said as its code. */
    @Test
    fun aNameIsSaidAsItIsShown() {
        val stopped = LogsFixtures.stopped()
        val hostile = stopped.copy(sources = stopped.sources.map { it.copy(label = it.label + "\u202Etxt") })
        assertTrue(said(LogsFixtures.lines(), hostile).single().endsWith("‹U+202E›txt stopped."))
    }

    @Test
    fun aFailedStreamIsSaid() {
        val failed = LogsFixtures.lines().copy(phase = LogPhase.Failed(LogFailure.Other(KubeFailure.Server(500, "etcdserver: timed out"))))
        assertEquals(listOf("The log stopped."), said(LogsFixtures.lines(), failed))
    }

    @Test
    fun theCapIsSaid() {
        val over = LogsFixtures.overCap().copy(notice = null)
        val refused = LogsFixtures.overCap()
        assertEquals(
            listOf("Following 12 of 15 sources.", "At most 12 sources at once. Hide one to show another."),
            said(LogsFixtures.lines(), over, over.copy(newLines = 1), refused, refused.copy(newLines = 2)),
        )
    }

    /** The sources sheet is where a phone's user meets the limit; what is around a sheet is closed off, what happens is not. */
    @Test
    fun theCapIsSaidInTheSourcesSheet() {
        val open = LogsFixtures.sourcesSheet()
        assertEquals(
            listOf("At most 12 sources at once. Hide one to show another."),
            said(open, open.copy(notice = LogsNotice.CapReached)).drop(1),
        )
    }

    @Test
    fun aFailedStreamIsSaidOverTheSheetOfALine() {
        val open = LogsFixtures.lineSheet()
        val failed = open.copy(phase = LogPhase.Failed(LogFailure.Other(KubeFailure.Server(500, "etcdserver: timed out"))))
        assertEquals(listOf("The log stopped."), said(open, failed))
    }

    /** One sentence is said at a time: what comes in one moment is one, in the order of the banners. */
    @Test
    fun whatHappensAtOnceIsSaidTogether() {
        val stopped = LogsFixtures.stopped()
        val label = stopped.failed.single().label
        val lost = stopped.copy(phase = LogPhase.Failed(LogFailure.Other(KubeFailure.Server(500, "etcdserver: timed out"))))
        assertEquals(listOf("The log stopped. $label stopped."), said(LogsFixtures.lines(), lost, lost.copy(newLines = 1)))
        val refused = LogsFixtures.overCap()
        assertEquals(
            listOf("Following 12 of 15 sources. At most 12 sources at once. Hide one to show another."),
            said(LogsFixtures.lines(), refused),
        )
    }

    @Test
    fun theTitleOfARefusalIsAHeading() = uiTest(compactLight) {
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.forbidden(), onIntent = {}) } }
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        onNode(hasText("No permission", substring = true) and heading).assertExists()
    }

    @Test
    fun theSheetsOfTheLogCloseItOff() = listOf(LogsFixtures.sourcesSheet(), LogsFixtures.lineSheet()).forEach { state ->
        uiTest(compactLight) {
            setContent { Themed(compactLight) { LogsScreen(state, onIntent = {}) } }
            // And what is said once as the log opens, "Following 12 of 15 sources."
            assertOnlyTheSheetIsInReach(alsoInReach = setOf(ANNOUNCEMENT_TAG))
        }
    }

    private companion object {
        /** The tag of a line, without its key. */
        val LINE = logRowTag(0).removeSuffix("0")
    }
}
