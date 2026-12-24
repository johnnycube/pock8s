package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a row and the bars over the list still say with large text, without colour and to a screen reader. */
@OptIn(ExperimentalTestApi::class)
class ListReadabilityTest {
    private val intents = mutableListOf<ListIntent>()
    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    /** The row had a fixed 56 dp: at 200 % only the top of the status line was drawn. */
    @Test
    fun atTwiceTheFontSizeNameStatusAndColumnsAreDrawnWhole() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 1600,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val state = ListFixtures.ready()
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(compactLight) { ResourceListScreen(state, onIntent = {}) }
            }
        }
        waitForIdle()
        val failing = state.rows.single { it.reason == "CrashLoopBackOff" }.key
        val row = onNodeWithTag(rowTag(failing)).getUnclippedBoundsInRoot()
        listOf("api-7d9f8-q8w2e", "CrashLoopBackOff", "14 restarts").forEach { text ->
            val line = onNode(hasAnyAncestor(hasTestTag(rowTag(failing))) and hasText(text, substring = true), useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            // A line of the smallest text of the row is 32 dp high at twice the font size; a cut one had what was left.
            assertTrue(line.height >= 30.dp, "'$text' is cut to ${line.height}")
            assertTrue(line.top >= row.top && line.bottom <= row.bottom, "'$text' is outside its row")
        }
    }

    /** Regression: a list with rows whose watch gave up had no way to ask again. */
    @Test
    fun aStaleListWhoseWatchGaveUpOffersRetryAndSaysSo() = uiTest(compactLight) {
        setContent {
            Themed(compactLight) { ResourceListScreen(ListFixtures.unreachable(reconnecting = false), onIntent = { intents += it }) }
        }

        onNode(polite and SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("The cluster cannot be reached")))
            .assertExists("announced once, without the age that ticks")
        onNodeWithTag(RETRY_TAG).performClick()
        assertEquals(listOf<ListIntent>(ListIntent.Retry), intents)
    }

    @Test
    fun aListThatReconnectsByItselfOffersNoRetry() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ResourceListScreen(ListFixtures.unreachable(reconnecting = true), onIntent = {}) } }

        onNodeWithTag(RETRY_TAG).assertDoesNotExist()
        onNode(hasText("Unreachable for 3m", substring = true)).assertExists()
    }

    @Test
    fun aMessageOfTheListIsAnnounced() = uiTest(compactLight) {
        val state = ListFixtures.ready().copy(message = ListMessage.DrillFailed(KubeFailure.Timeout))
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = {}) } }

        onNode(hasText("Could not open the children", substring = true), useUnmergedTree = true).assert(polite)
    }

    @Test
    fun theRowOfTheOpenDetailIsSelectedForAScreenReader() = uiTest(mediumLight) {
        val state = ListFixtures.ready()
        setContent { Themed(mediumLight) { ListFixtures.Screen(state) } }

        onNodeWithTag(rowTag(state.rows[0].key)).assertIsSelected()
        assertNull(onNodeWithTag(rowTag(state.rows[1].key)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
    }

    /** While the Retry runs the bar keeps its place with the button busy, so it is not announced again when it fails too. */
    @Test
    fun theBarStaysWhileItsRetryRuns() = uiTest(compactLight) {
        var state by mutableStateOf(ListFixtures.unreachable(reconnecting = false))
        setContent {
            Themed(compactLight) {
                ResourceListScreen(state, onIntent = {
                    intents += it
                    if (it == ListIntent.Retry) state = state.copy(phase = ListPhase.Syncing)
                })
            }
        }

        onNodeWithTag(RETRY_TAG).performClick()
        onNodeWithTag(RETRY_TAG).assertExists().performClick()
        assertEquals(1, intents.count { it == ListIntent.Retry }, "a busy button takes no second tap")

        state = ListFixtures.ready()
        waitForIdle()
        onNodeWithTag(RETRY_TAG).assertDoesNotExist()
    }

    @Test
    fun aKindWithoutHealthClaimsNoneInTheList() = uiTest(compactLight) {
        setContent {
            Themed(compactLight) { ResourceListScreen(ListFixtures.ready(ListFixtures.configMaps, drills = false), onIntent = {}) }
        }

        onNode(hasText("nginx", substring = true)).assertExists()
        onNode(hasText("Unknown", substring = true), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aRowOfThePhoneListSaysItsStateBesideTheServersReason() = uiTest(compactLight) {
        val state = ListFixtures.ready()
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = {}) } }

        val failing = state.rows.single { it.reason == "CrashLoopBackOff" }.key
        onNodeWithTag(rowTag(failing)).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Failed"))
    }
}
