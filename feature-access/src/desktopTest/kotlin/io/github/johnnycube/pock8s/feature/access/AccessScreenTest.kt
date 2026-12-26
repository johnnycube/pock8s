package io.github.johnnycube.pock8s.feature.access

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import io.github.johnnycube.pock8s.domain.rbac.AccessRow
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.activity.ActivityTiming
import io.github.johnnycube.pock8s.ui.activity.BUTTON_PROGRESS_TAG
import io.github.johnnycube.pock8s.ui.activity.LocalActivityTiming
import io.github.johnnycube.pock8s.ui.activity.STALE_CONTENT_TAG
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.ThemedInRealTime
import io.github.johnnycube.pock8s.ui.testing.assertLoadingIsSaidOnce
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AccessScreenTest {
    /** Each of the three roles reads as its rules say, on a phone. */
    @Test
    fun theThreeRolesShowTheirRules() = uiTest(compactLight) {
        var state by mutableStateOf(AccessFixtures.of(AccessRoles.clusterAdmin))
        setContent { Themed(compactLight) { AccessScreen(state, onIntent = {}) } }
        onNodeWithText("system:admin").assertIsDisplayed()
        onNodeWithText("*.*").assertIsDisplayed()

        state = AccessFixtures.of(AccessRoles.namespaceViewer)
        waitForIdle()
        onNodeWithText("system:serviceaccount:shop:viewer").assertIsDisplayed()
        onNodeWithTag(ACCESS_LIST_TAG).performScrollToNode(hasText("pods/log"))
        onNodeWithText("pods/log").assertIsDisplayed()
        assertEquals(0, onAllNodes(hasText("secrets")).fetchSemanticsNodes().size)

        state = AccessFixtures.of(AccessRoles.narrow)
        waitForIdle()
        onNodeWithTag(ACCESS_LIST_TAG).performScrollToNode(hasText("deployments.apps/scale"))
        onNodeWithText("deployments.apps/scale").assertIsDisplayed()
        onNodeWithText("get patch").assertIsDisplayed()
        onNodeWithTag(ACCESS_LIST_TAG).performScrollToNode(hasText("app-config"))
        onNodeWithText("app-config").assertIsDisplayed()
        onNodeWithTag(ACCESS_LIST_TAG).performScrollToNode(hasText("Not listed means not granted in this namespace."))
    }

    @Test
    fun expandedShowsKubectlsColumns() = uiTest(expandedLight) {
        setContent { Themed(expandedLight) { AccessScreen(AccessFixtures.of(AccessRoles.narrow), onIntent = {}) } }
        for (column in listOf("Resources", "Non-resource URLs", "Resource names", "Verbs")) onNodeWithText(column).assertIsDisplayed()
        onNodeWithText("deployments.apps/scale").assertIsDisplayed()
        onNodeWithTag(ACCESS_LIST_TAG).performScrollToNode(hasText("app-config"))
        onNodeWithText("app-config").assertIsDisplayed()
    }

    @Test
    fun refreshAndCopySendWhatTheySay() = uiTest(compactLight) {
        val intents = mutableListOf<AccessIntent>()
        val copied = mutableListOf<String>()
        setContent {
            Themed(compactLight) {
                AccessScreen(AccessFixtures.of(AccessRoles.namespaceViewer), onIntent = { intents += it }, onCopy = { copied += it })
            }
        }

        onNodeWithText("Refresh").performClick()
        onNodeWithText("Copy check for admin").performClick()

        assertEquals(listOf<AccessIntent>(AccessIntent.Refresh), intents)
        assertEquals(listOf("kubectl auth can-i --list -n shop --as=system:serviceaccount:shop:viewer"), copied)
    }

    /** Spec, "RBAC-aware UI": an incomplete review shows as unknown, with the server's reason. */
    @Test
    fun anIncompleteReviewShowsTheRestAsUnknown() = uiTest(compactLight) {
        setContent { Themed(compactLight) { AccessScreen(AccessFixtures.incomplete(), onIntent = {}) } }
        onNodeWithTag(ACCESS_INCOMPLETE_TAG).assertIsDisplayed()
        onNodeWithText("This list is incomplete").assertIsDisplayed()
        onNodeWithText(AccessHarness.WEBHOOK_REASON).assertIsDisplayed()
        onNodeWithTag(ACCESS_LIST_TAG).performScrollToNode(hasText("Everything else"))
        onNodeWithText("Unknown").assertExists()
        assertEquals(0, onAllNodes(hasText("Not listed means not granted in this namespace.")).fetchSemanticsNodes().size)
    }

    /** Spec, "Loading and waiting": a refresh keeps the rules, dimmed and inert, and the button takes no second tap. */
    @Test
    fun aRefreshKeepsTheRulesDimmedUntilTheNewOnesArrive() = uiTest(compactLight) {
        val intents = mutableListOf<AccessIntent>()
        var state by mutableStateOf(AccessFixtures.of(AccessRoles.namespaceViewer))
        setContent { Themed(compactLight) { AccessScreen(state, onIntent = { intents += it }) } }
        onNodeWithTag(ACCESS_REFRESH_TAG).performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag(ACCESS_REFRESH_TAG).assertIsFocused()

        state = AccessFixtures.refreshing()
        waitForIdle()
        onNodeWithTag(STALE_CONTENT_TAG, useUnmergedTree = true).assertExists()
        val description = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading your access in shop"))
        onNode(description).assertExists()
        // Enabled and focused while it refreshes, so a keyboard user keeps the focus; a tap runs no second refresh.
        onNodeWithTag(ACCESS_REFRESH_TAG).assertIsEnabled().assertIsFocused()
        onNodeWithTag(ACCESS_REFRESH_TAG).performClick()
        assertEquals(emptyList<AccessIntent>(), intents)

        state = AccessFixtures.of(AccessRoles.namespaceViewer)
        waitForIdle()
        assertEquals(0, onAllNodesWithTag(STALE_CONTENT_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** The rules fade when the bar comes, after its delay, and never without it. */
    @Test
    fun theRulesFadeTogetherWithTheBar() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        setContent {
            Themed(compactLight) {
                CompositionLocalProvider(LocalActivityTiming provides ActivityTiming.Default) {
                    AccessScreen(AccessFixtures.refreshing(), onIntent = {})
                }
            }
        }
        val both = List(60) {
            mainClock.advanceTimeBy(16)
            val faded = onAllNodesWithTag(STALE_CONTENT_TAG).fetchSemanticsNodes().size
            assertEquals(faded, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size, "after ${(it + 1) * 16} ms")
            faded
        }
        assertEquals(listOf(0, 1), both.distinct())
    }

    /** The bar stays for its minimum time over the answer, and must not say then what the faded rules said before. */
    @Test
    fun aRefreshIsAnnouncedOnce() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(AccessFixtures.refreshing())
        setContent { ThemedInRealTime(compactLight) { AccessScreen(state, onIntent = {}) } }
        val answer = AccessFixtures.of(AccessRoles.namespaceViewer)
        // The button has the focus: a state of its own would be said beside the sentence.
        val button = onNodeWithTag(ACCESS_REFRESH_TAG).fetchSemanticsNode().config
        assertEquals(null, button.getOrNull(SemanticsProperties.StateDescription))
        assertLoadingIsSaidOnce("Loading your access in shop", from = STALE_CONTENT_TAG) { state = answer }
    }

    @Test
    fun theFirstLoadIsAnnouncedOnce() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(AccessFixtures.loading())
        setContent { ThemedInRealTime(compactLight) { AccessScreen(state, onIntent = {}) } }
        val answer = AccessFixtures.of(AccessRoles.namespaceViewer)
        assertLoadingIsSaidOnce("Loading your access in shop", from = ACCESS_SKELETON_TAG) { state = answer }
    }

    @Test
    fun theFirstLoadShowsPlaceholders() = uiTest(compactLight) {
        setContent { Themed(compactLight) { AccessScreen(AccessFixtures.loading(), onIntent = {}) } }
        onNodeWithTag(ACCESS_SKELETON_TAG).assertExists()
        assertEquals(0, onAllNodesWithTag(ACCESS_LIST_TAG).fetchSemanticsNodes().size)
    }

    @Test
    fun retryKeepsTheFailureInPlaceWithABusyButton() = uiTest(compactLight) {
        val intents = mutableListOf<AccessIntent>()
        var state by mutableStateOf(AccessFixtures.failed())
        setContent { Themed(compactLight) { AccessScreen(state, onIntent = { intents += it }) } }

        onNodeWithText("Retry").performClick()
        onNodeWithText("Retry").performSemanticsAction(SemanticsActions.RequestFocus)
        state = AccessFixtures.loading()
        waitForIdle()

        assertEquals(listOf<AccessIntent>(AccessIntent.Retry), intents)
        // Enabled and in focus while it retries; a tap runs no second retry.
        onNodeWithText("Retry").assertIsEnabled().assertIsFocused().performClick()
        assertEquals(listOf<AccessIntent>(AccessIntent.Retry), intents)
        onNodeWithText("etcdserver", substring = true).assertExists()
        onNodeWithTag(BUTTON_PROGRESS_TAG, useUnmergedTree = true).assertExists()
        assertEquals(0, onAllNodesWithTag(ACCESS_SKELETON_TAG).fetchSemanticsNodes().size)
    }

    @Test
    fun aLoginIsOfferedInsteadOfARetryThatWouldFail() = uiTest(compactLight) {
        val intents = mutableListOf<AccessIntent>()
        setContent { Themed(compactLight) { AccessScreen(AccessFixtures.loginRequired(), onIntent = { intents += it }) } }
        onNodeWithText("Log in").performClick()
        assertEquals(listOf<AccessIntent>(AccessIntent.Resolve), intents)
    }

    @Test
    fun scrollSurvivesRecreation() = uiTest(compactLight) {
        val restoration = RecreationTester(this)
        val viewer = AccessFixtures.of(AccessRoles.namespaceViewer)
        val state = viewer.copy(rows = (0 until 300).map { AccessRow("widgets$it.example.com", listOf("get", "list")) })
        restoration.setContent { Themed(compactLight) { AccessScreen(state, onIntent = {}, listState = rememberLazyListState()) } }
        onNodeWithTag(ACCESS_LIST_TAG).performScrollToIndex(200)

        restoration.recreate()

        onNodeWithText("widgets200.example.com").assertIsDisplayed()
        assertEquals(0, onAllNodes(hasText("widgets0.example.com")).fetchSemanticsNodes().size)
    }
}
