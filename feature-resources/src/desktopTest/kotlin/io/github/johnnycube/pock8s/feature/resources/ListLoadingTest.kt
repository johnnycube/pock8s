package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.activity.ActivityTiming
import io.github.johnnycube.pock8s.ui.activity.BUTTON_PROGRESS_TAG
import io.github.johnnycube.pock8s.ui.activity.LocalActivityTiming
import io.github.johnnycube.pock8s.ui.activity.STALE_CONTENT_TAG
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.ThemedInRealTime
import io.github.johnnycube.pock8s.ui.testing.assertLoadingIsSaidOnce
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The list while it loads (spec, "Loading and waiting"): nothing for a fast answer, placeholder rows in the rows'
 * places for a slow one, the previous namespace's rows dimmed and inert after a switch, and a failure that keeps its
 * place while its Retry runs.
 */
@OptIn(ExperimentalTestApi::class)
class ListLoadingTest {
    private val intents = mutableListOf<ListIntent>()

    private fun syncing(scope: String = "shop") =
        ResourceListState(
            clusterId = ListFixtures.lab,
            kindLabel = "pods",
            scope = NamespaceScope.Named(scope),
            cluster = "LAB",
            now = ListFixtures.now,
        )

    @Test
    fun aFastListGoesFromBlankStraightToRows() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(syncing())
        setContent {
            Themed(compactLight) {
                CompositionLocalProvider(LocalActivityTiming provides ActivityTiming.Default) {
                    ResourceListScreen(state, onIntent = {})
                }
            }
        }
        // Whole frames: the test clock rounds every step up to the 16 ms frame.
        repeat(20) {
            mainClock.advanceTimeBy(16)
            assertEquals(0, onAllNodesWithTag(LIST_SKELETON_TAG).fetchSemanticsNodes().size, "skeleton after ${(it + 1) * 16} ms")
            assertEquals(0, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size)
        }
        state = ListFixtures.ready()
        mainClock.advanceTimeBy(1_000)
        onNodeWithTag(LIST_TAG).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(LIST_SKELETON_TAG).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size)
    }

    @Test
    fun aSlowListShowsPlaceholderRowsWhereTheRowsWillBe() = uiTest(compactLight) {
        var state by mutableStateOf(syncing())
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = {}) } }

        onNodeWithTag(LIST_SKELETON_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading pods in shop")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
        onNodeWithTag(ACTIVITY_BAR_TAG).assertExists()
        val placeholders = onNodeWithTag(LIST_SKELETON_TAG).getBoundsInRoot()

        state = ListFixtures.ready()
        waitForIdle()
        assertEquals(placeholders.top, onNodeWithTag(LIST_TAG).getBoundsInRoot().top, "the rows start where the placeholders did")
        assertEquals(0, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size, "a running watch shows no activity")
    }

    @Test
    fun aRelistKeepsTheRowsAndRunsTheBarAboveThem() = uiTest(compactLight) {
        val ready = ListFixtures.ready()
        setContent { Themed(compactLight) { ResourceListScreen(ready.copy(phase = ListPhase.Syncing, refreshing = true), onIntent = {}) } }

        onNodeWithTag(LIST_TAG).assertIsDisplayed()
        onNodeWithTag(ACTIVITY_BAR_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading pods in shop")))
        assertEquals(0, onAllNodesWithTag(LIST_SKELETON_TAG).fetchSemanticsNodes().size)
    }

    @Test
    fun aNamespaceSwitchKeepsTheOldRowsDimmedAndInertUntilTheNewOnesArrive() = uiTest(compactLight) {
        val previous = ListFixtures.ready()
        var state by mutableStateOf(syncing("kube-system"))
        setContent {
            Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }, previous = previous) }
        }

        // The old rows hold the page; screen readers hear only that the new namespace loads, never the old names.
        val stale = onNodeWithTag(LIST_STALE_TAG, useUnmergedTree = true)
        stale.assertExists()
        assertEquals(0, onAllNodesWithText(previous.rows.first().ref.name, substring = true).fetchSemanticsNodes().size)
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading pods in kube-system")))
            .performClick()
        assertTrue(intents.none { it is ListIntent.Drill || it is ListIntent.OpenDetail }, "a stale row took a tap: $intents")

        state = ListFixtures.ready().copy(scope = NamespaceScope.Named("kube-system"))
        waitForIdle()
        onNodeWithTag(LIST_TAG).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(LIST_STALE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** Faded rows never stand without the sign that says why: the bar does not wait its 400 ms over them. */
    @Test
    fun theBarRunsOverTheOldRowsFromTheirFirstFrame() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(syncing("kube-system"))
        setContent {
            Themed(compactLight) {
                CompositionLocalProvider(LocalActivityTiming provides ActivityTiming.Default) {
                    ResourceListScreen(state, onIntent = {}, previous = ListFixtures.ready())
                }
            }
        }
        repeat(40) {
            onNodeWithTag(LIST_STALE_TAG, useUnmergedTree = true).assertExists()
            assertEquals(1, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size, "no bar after ${it * 16} ms")
            mainClock.advanceTimeBy(16)
        }
        state = ListFixtures.ready().copy(scope = NamespaceScope.Named("kube-system"))
        mainClock.advanceTimeBy(1_000)
        assertEquals(0, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size)
    }

    /** The bar stays for its minimum time over the answer, and must not say then what the placeholders said before. */
    @Test
    fun theFirstLoadIsAnnouncedOnce() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(syncing())
        setContent { ThemedInRealTime(compactLight) { ResourceListScreen(state, onIntent = {}) } }
        assertLoadingIsSaidOnce("Loading pods in shop", from = LIST_SKELETON_TAG) { state = ListFixtures.ready() }
    }

    @Test
    fun aNamespaceSwitchIsAnnouncedOnce() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(syncing("kube-system"))
        setContent { ThemedInRealTime(compactLight) { ResourceListScreen(state, onIntent = {}, previous = ListFixtures.ready()) } }
        val answer = ListFixtures.ready().copy(scope = NamespaceScope.Named("kube-system"))
        assertLoadingIsSaidOnce("Loading pods in kube-system", from = STALE_CONTENT_TAG) { state = answer }
    }

    @Test
    fun previousRowsAreNotReusedOnceTheListHasItsOwn() = uiTest(compactLight) {
        val previous = ListFixtures.ready()
        val failed = syncing("kube-system").copy(phase = ListPhase.Failed(KubeFailure.Server(500, "etcd timeout")))
        setContent { Themed(compactLight) { ResourceListScreen(failed, onIntent = {}, previous = previous) } }

        assertEquals(0, onAllNodesWithTag(LIST_STALE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        onNodeWithText("etcd timeout", substring = true).assertExists()
    }

    /** No "showing last known data" for ever: the cause in its words, and a Retry. */
    @Test
    fun aLoginThatCannotBeReadShowsItsCauseWithRetry() = uiTest(compactLight) {
        val failed = syncing().copy(phase = ListPhase.Failed(KubeFailure.Unexpected("The login could not be read")))
        setContent { Themed(compactLight) { ResourceListScreen(failed, onIntent = { intents += it }) } }

        onNodeWithText("The login could not be read", substring = true).assertIsDisplayed()
        onNodeWithTag(RETRY_TAG).performClick()
        assertTrue(ListIntent.Retry in intents, "$intents")
    }

    @Test
    fun retryKeepsTheFailureInPlaceWithABusyButton() = uiTest(compactLight) {
        var state by mutableStateOf(syncing().copy(phase = ListPhase.Failed(KubeFailure.Server(500, "etcd timeout"))))
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }) } }
        val button = onNodeWithTag(RETRY_TAG).getBoundsInRoot()

        onNodeWithTag(RETRY_TAG).performClick()
        assertEquals(listOf<ListIntent>(ListIntent.Retry), intents.filterNot { it is ListIntent.HoldOrder })
        onNodeWithTag(RETRY_TAG).performSemanticsAction(SemanticsActions.RequestFocus)
        state = syncing()
        waitForIdle()

        onNodeWithText("etcd timeout", substring = true).assertExists()
        // Enabled and focused while it retries; a tap runs no second retry.
        onNodeWithTag(RETRY_TAG).assertIsEnabled().assertIsFocused().performClick()
        assertEquals(listOf<ListIntent>(ListIntent.Retry), intents.filterNot { it is ListIntent.HoldOrder })
        assertEquals(button, onNodeWithTag(RETRY_TAG).getBoundsInRoot(), "the busy button keeps its size")
        onNodeWithTag(BUTTON_PROGRESS_TAG, useUnmergedTree = true).assertExists()
        assertEquals(0, onAllNodesWithTag(LIST_SKELETON_TAG).fetchSemanticsNodes().size)

        state = ListFixtures.ready()
        waitForIdle()
        onNodeWithTag(LIST_TAG).assertIsDisplayed()
        onNodeWithText("etcd timeout", substring = true).assertDoesNotExist()
    }
}
