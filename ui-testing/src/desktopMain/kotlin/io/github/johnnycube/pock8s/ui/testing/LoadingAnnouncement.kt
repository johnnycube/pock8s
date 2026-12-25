package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithTag
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.activity.ActivityTiming
import io.github.johnnycube.pock8s.ui.activity.LocalActivityTiming
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [Themed] with the app's own delays instead of none, for a test that drives the clock. */
@Composable
fun ThemedInRealTime(variant: ScreenshotVariant, content: @Composable () -> Unit) = Themed(variant) {
    CompositionLocalProvider(LocalActivityTiming provides ActivityTiming.Default, content = content)
}

/**
 * While something loads, a screen reader hears [description] once: politely, from the one element tagged [from] (the
 * placeholders or the faded rows, over which the bar is silent). [answer] then arrives soon after the bar, so the bar
 * stays for the rest of its minimum time over what came, and in no frame of it does an element say [description] again.
 *
 * Needs a screen that loads, in [ThemedInRealTime], and a clock that does not advance by itself.
 */
@OptIn(ExperimentalTestApi::class)
fun DesktopComposeUiTest.assertLoadingIsSaidOnce(description: String, from: String, answer: () -> Unit) {
    val says = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(description))
    fun told(): List<SemanticsNode> = onAllNodes(says).fetchSemanticsNodes()
    fun bars(): Int = onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size

    var frames = 0
    while (bars() == 0) {
        assertTrue(frames++ < FRAMES, "the bar never came")
        mainClock.advanceTimeBy(FRAME_MILLIS)
    }
    // Over faded rows the bar is there from their first frame, one before its minimum time starts.
    repeat(3) { mainClock.advanceTimeBy(FRAME_MILLIS) }
    val speaker = told().also { assertEquals(1, it.size, "elements that say '$description' while it loads") }.single()
    assertEquals(from, speaker.config.getOrNull(SemanticsProperties.TestTag))
    assertEquals(ProgressBarRangeInfo.Indeterminate, speaker.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo))
    assertEquals(LiveRegionMode.Polite, speaker.config.getOrNull(SemanticsProperties.LiveRegion), "'$description' is not announced")

    answer()
    mainClock.advanceTimeBy(FRAME_MILLIS)
    assertEquals(1, bars(), "the bar left at once, so this proves nothing about its minimum time")
    frames = 0
    while (bars() > 0) {
        assertEquals(0, told().size, "'$description' is said again ${frames * FRAME_MILLIS} ms after the answer")
        assertTrue(frames++ < FRAMES, "the bar never left")
        mainClock.advanceTimeBy(FRAME_MILLIS)
    }
    assertEquals(0, told().size, "'$description' is said after the bar has left")
}

private const val FRAME_MILLIS = 16L

/** Longer than the delay and the minimum time of the bar. */
private const val FRAMES = 60
