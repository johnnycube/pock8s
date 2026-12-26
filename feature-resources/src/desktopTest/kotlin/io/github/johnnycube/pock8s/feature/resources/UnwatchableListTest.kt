package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * Regression: a list of PodMetrics, which the server lists but does not watch, said "Reconnecting" and "Unreachable for
 * 4 s" for ever, and read like a bad mobile connection. Such a list says what it is in a quiet note with a Refresh, and
 * a verb the server refuses is told as that, never as a connection that failed.
 */
@OptIn(ExperimentalTestApi::class)
class UnwatchableListTest {
    private val intents = mutableListOf<ListIntent>()

    @Test
    fun aListedKindSaysItIsRefreshedAndOffersRefresh() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ResourceListScreen(polled(), onIntent = { intents += it }) } }

        onNodeWithText("This kind cannot be watched; pock8s refreshes it every 30 s").assertIsDisplayed()
        onNodeWithTag(LIST_TAG).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size, "nothing runs, nothing reconnects")
        assertEquals(0, onAllNodesWithText("Reconnecting", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("Unreachable", substring = true).fetchSemanticsNodes().size)

        onNodeWithTag(POLLED_REFRESH_TAG).performClick()
        assertEquals(listOf<ListIntent>(ListIntent.Refresh), intents)
    }

    @Test
    fun aWatchedKindHasNoNote() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ResourceListScreen(ListFixtures.ready(), onIntent = {}) } }
        assertEquals(0, onAllNodesWithTag(POLLED_NOTE_TAG).fetchSemanticsNodes().size)
    }

    @Test
    fun aVerbTheServerRefusesIsNamedAndNotCalledAnOutage() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ResourceListScreen(notAllowed(), onIntent = { intents += it }) } }

        onNodeWithText("Could not list tokenreviews").assertIsDisplayed()
        onNodeWithText("The server does not allow listing TokenReview.").assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("cannot be reached", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("Reconnecting", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size)
        // The same request gets the same answer: no Retry that could never change anything.
        assertEquals(0, onAllNodesWithTag(RETRY_TAG).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("Retry").fetchSemanticsNodes().size)
    }

    @Test
    fun aRefusedWatchNamesTheWatch() = uiTest(compactLight) {
        val refused = KubeFailure.NotAllowed("watch", "PodMetrics", "watch is not supported on resources of kind pods.metrics.k8s.io")
        val state =
            ResourceListState(
                clusterId = ListFixtures.lab,
                kindLabel = "pods",
                scope = NamespaceScope.Named("shop"),
                phase = ListPhase.Failed(refused),
            )
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = {}) } }
        onNodeWithText("The server does not allow watching PodMetrics.").assertIsDisplayed()
    }

    internal companion object {
        fun polled(): ResourceListState = ListFixtures.ready().copy(refreshEvery = 30.seconds, cluster = "LAB", now = ListFixtures.now)

        fun notAllowed(): ResourceListState = ResourceListState(
            clusterId = ListFixtures.lab,
            kindLabel = "tokenreviews",
            scope = NamespaceScope.ClusterWide,
            phase = ListPhase.Failed(KubeFailure.NotAllowed("list", "TokenReview")),
            cluster = "LAB",
            now = ListFixtures.now,
        )
    }
}
