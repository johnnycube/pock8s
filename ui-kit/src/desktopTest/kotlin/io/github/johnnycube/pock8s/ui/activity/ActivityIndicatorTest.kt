package io.github.johnnycube.pock8s.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The indicators on the real frame clock: the no-flash timing, zero layout impact, reduced motion and semantics. */
@OptIn(ExperimentalTestApi::class)
class ActivityIndicatorTest {
    private fun test(
        motion: MotionDurationScale? = null,
        block: DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(
        width = 400,
        height = 300,
        effectContext = motion ?: EmptyCoroutineContext,
        testTimeout = 5.minutes,
        block = block,
    )

    @Composable
    private fun Themed(timing: ActivityTiming, content: @Composable () -> Unit) = Pock8sTheme(ThemeVariant.DARK) {
        CompositionLocalProvider(LocalActivityTiming provides timing, content = content)
    }

    private fun DesktopComposeUiTest.barCount() = onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size

    @Test
    fun aFastAnswerNeverShowsTheBar() = test {
        mainClock.autoAdvance = false
        var active by mutableStateOf(true)
        setContent { Themed(ActivityTiming.Default) { ActivityBar(active, "Loading pods in shop") } }
        repeat(20) {
            mainClock.advanceTimeBy(16)
            assertEquals(0, barCount(), "visible after ${(it + 1) * 16} ms")
        }
        active = false
        mainClock.advanceTimeBy(2_000)
        assertEquals(0, barCount())
    }

    @Test
    fun aSlowAnswerShowsTheBarAfterTheDelayAndKeepsItForTheMinimum() = test {
        mainClock.autoAdvance = false
        var active by mutableStateOf(true)
        setContent { Themed(ActivityTiming.Default) { ActivityBar(active, "Loading pods in shop") } }
        mainClock.advanceTimeBy(350)
        assertEquals(0, barCount())
        mainClock.advanceTimeBy(100)
        onNodeWithTag(ACTIVITY_BAR_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading pods in shop")))

        // The answer comes right after: the bar stays for the minimum, then goes.
        active = false
        mainClock.advanceTimeBy(200)
        assertEquals(1, barCount())
        mainClock.advanceTimeBy(500)
        assertEquals(0, barCount())
    }

    /** What the user did not ask for is seen, and can be found, and interrupts nobody. */
    @Test
    fun aBarThatIsNotAnnouncedIsNoLiveRegion() = test {
        setContent { Themed(ActivityTiming.Still) { ActivityBar(true, "Checking clusters", announced = false) } }
        onNodeWithTag(ACTIVITY_BAR_TAG)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Checking clusters")))
    }

    @Test
    fun theBarTakesNoSpaceSoShowingItMovesNothing() = test {
        var active by mutableStateOf(false)
        setContent {
            Themed(ActivityTiming.Still) {
                Column {
                    Text("header", Modifier.testTag("header"))
                    ActivityBar(active, "Loading pods in shop")
                    Text("first row", Modifier.testTag("row"))
                }
            }
        }
        val before = onNodeWithTag("row").getBoundsInRoot()
        active = true
        waitForIdle()
        assertEquals(1, barCount())
        assertEquals(before, onNodeWithTag("row").getBoundsInRoot())
        assertEquals(onNodeWithTag("header").getBoundsInRoot().bottom, onNodeWithTag("row").getBoundsInRoot().top)
    }

    @Test
    fun withAnimationsOffTheBarStillShowsAStaticSegment() = test(
        motion = object : MotionDurationScale {
            override val scaleFactor: Float = 0f
        },
    ) {
        val accent = Pock8sColors.Dark.accent
        setContent {
            Themed(ActivityTiming(Duration.ZERO, Duration.ZERO, Duration.ZERO)) {
                Column(Modifier.fillMaxWidth().height(40.dp).padding(top = 10.dp).testTag("host")) {
                    ActivityBar(active = true, description = "Loading pods in shop")
                }
            }
        }
        val pixels = onNodeWithTag("host").captureToImage().toPixelMap()
        // The tag sits inside the padding, so the bar runs on the first two rows of the image.
        val row = 1
        // The static segment is centred: drawn in the middle, only the faint track at the edges.
        assertEquals(accent, pixels[pixels.width / 2, row].copy(alpha = 1f))
        assertTrue(pixels[pixels.width / 2, row].alpha > 0.99f)
        assertTrue(pixels[4, row].alpha < 0.5f, "edge ${pixels[4, row]}")
        assertEquals(0f, pixels[pixels.width / 2, row + 1].alpha, "the bar is two rows high and draws nothing below")
    }

    /** Three quarters of a ring that stands still: as much of it now as later, and at the same place. */
    @Test
    fun withAnimationsOffTheSpinnerIsAStillArc() = test(
        motion = object : MotionDurationScale {
            override val scaleFactor: Float = 0f
        },
    ) {
        mainClock.autoAdvance = false
        setContent {
            Themed(ActivityTiming.Default) {
                ActivitySpinner(Modifier.size(40.dp).testTag("spinner"), color = Color.White, strokeWidth = 4.dp)
            }
        }
        fun drawn() = onNodeWithTag("spinner").captureToImage().toPixelMap().let { pixels ->
            (0 until pixels.height).flatMap { y ->
                (0 until pixels.width).filter { x -> pixels[x, y].alpha > 0.5f }.map { x -> x to y }
            }.toSet()
        }
        mainClock.advanceTimeBy(100)
        val first = drawn()
        // A ring of 40 dp, 4 dp wide, has about 450 pixels.
        assertTrue(first.size in 280..400, "${first.size} pixels are drawn")
        mainClock.advanceTimeBy(330)
        assertEquals(first, drawn())
    }

    /** An enabled busy button tells a screen reader that it loads, from the first moment, and says nothing when idle. */
    @Test
    fun aBusyButtonThatStaysEnabledSaysItIsLoading() = test {
        mainClock.autoAdvance = false
        var busy by mutableStateOf(false)
        setContent {
            Themed(ActivityTiming.Default) {
                Button(onClick = {}, modifier = Modifier.testTag("button")) { ButtonProgress(busy) { Text("Refresh") } }
            }
        }
        mainClock.advanceTimeBy(16)
        onNodeWithTag("button").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        busy = true
        mainClock.advanceTimeBy(100)
        // Before the spinner's delay: no ring yet, but the state is already said.
        assertEquals(0, onAllNodesWithTag(BUTTON_PROGRESS_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        onNodeWithTag("button").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Loading"))
        busy = false
        mainClock.advanceTimeBy(2_000)
        onNodeWithTag("button").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun aBusyButtonKeepsItsSizeAndSaysItIsInProgress() = test {
        var busy by mutableStateOf(false)
        setContent {
            Themed(ActivityTiming.Still) {
                Button(onClick = {}, enabled = !busy, modifier = Modifier.testTag("button")) {
                    ButtonProgress(busy) { Text("Test connection") }
                }
            }
        }
        val idle = onNodeWithTag("button").getBoundsInRoot()
        assertEquals(0, onAllNodesWithTag(BUTTON_PROGRESS_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        busy = true
        waitForIdle()
        assertEquals(idle, onNodeWithTag("button").getBoundsInRoot())
        onNodeWithTag(BUTTON_PROGRESS_TAG, useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
        // The label is invisible but still the button's name.
        onNodeWithText("Test connection").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
    }

    /** Placeholders speak for the silent bar over them; without a description they are decoration and say nothing. */
    @Test
    fun placeholdersAreAnnouncedWhenTheyHaveADescription() = test {
        var description by mutableStateOf<String?>("Loading pods in shop")
        setContent { Themed(ActivityTiming.Still) { Skeleton(description) { Text("shape") } } }
        onNodeWithTag(SKELETON_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading pods in shop")))
        description = null
        waitForIdle()
        onNodeWithTag(SKELETON_TAG)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
    }

    @Test
    fun staleContentTakesNoTapsAndSpeaksOnlyAsLoading() = test {
        var stale by mutableStateOf(true)
        var clicked = false
        setContent {
            Themed(ActivityTiming.Still) {
                StaleContent(stale, "Loading pods in kube-system") {
                    Button(onClick = { clicked = true }) { Text("api-7d9f8") }
                }
            }
        }
        assertEquals(0, onRoot().fetchSemanticsNode().let { root -> countText(root, "api-7d9f8") })
        onNodeWithContentDescription("Loading pods in kube-system").performClick()
        assertFalse(clicked, "a stale row took a tap")

        stale = false
        waitForIdle()
        onNodeWithText("api-7d9f8").performClick()
        assertTrue(clicked)
    }

    /** The rows are faint while they wait to be replaced, and say once and politely what loads. */
    @Test
    fun staleContentFadesTo38PercentIn150MillisAndIsAnnounced() = test {
        mainClock.autoAdvance = false
        var stale by mutableStateOf(false)
        setContent { Themed(ActivityTiming.Default) { StaleSample { stale } } }
        assertEquals(1f, alphaOfSample(), 0.01f)
        stale = true
        mainClock.advanceTimeBy(96)
        val half = alphaOfSample()
        assertTrue(half > 0.4f && half < 0.99f, "it jumped to $half")
        mainClock.advanceTimeBy(160)
        assertEquals(0.38f, alphaOfSample(), 0.01f)
        onNodeWithTag(STALE_CONTENT_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading pods in kube-system")))
        stale = false
        mainClock.advanceTimeBy(320)
        assertEquals(1f, alphaOfSample(), 0.01f)
    }

    @Test
    fun withAnimationsOffStaleContentIsFaintWithoutAFade() = test(
        motion = object : MotionDurationScale {
            override val scaleFactor: Float = 0f
        },
    ) {
        mainClock.autoAdvance = false
        var stale by mutableStateOf(false)
        setContent { Themed(ActivityTiming.Default) { StaleSample { stale } } }
        stale = true
        mainClock.advanceTimeBy(48)
        assertEquals(0.38f, alphaOfSample(), 0.01f)
    }

    @Composable
    private fun StaleSample(stale: () -> Boolean) = Box(Modifier.testTag("sample")) {
        StaleContent(stale(), "Loading pods in kube-system") { Box(Modifier.size(20.dp).background(Color.White)) }
    }

    private fun DesktopComposeUiTest.alphaOfSample(): Float = onNodeWithTag("sample").captureToImage().toPixelMap()[10, 10].alpha

    private fun countText(node: SemanticsNode, text: String): Int =
        (if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) 1 else 0) +
            node.children.sumOf { countText(it, text) }
}
