package io.github.johnnycube.pock8s.feature.events

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.testing.Fixtures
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
class EventsScreenTest {
    @Test
    fun rowsAndChipsSendIntents() = uiTest(compactLight) {
        val intents = mutableListOf<EventsIntent>()
        val state = EventsFixtures.ready()
        setContent { Themed(compactLight) { EventsScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(eventRowTag(state.rows.first().key)).performClick()
        onNodeWithText("Warnings (3)").performClick()
        onNodeWithText("Grouped").performClick()

        assertEquals(
            listOf(EventsIntent.OpenInvolved(EventsHarness.pod), EventsIntent.ToggleWarnings, EventsIntent.ToggleGrouped),
            intents,
        )
    }

    /** A live update above the viewport keeps what the user reads in place: rows are keyed. */
    @Test
    fun liveUpdatesKeepTheScrollPosition() = uiTest(compactLight) {
        val events = EventsHarness.many(300)
        var state by mutableStateOf(EventsFixtures.ready(events, grouped = false))
        setContent { Themed(compactLight) { EventsScreen(state, onIntent = {}, listState = rememberLazyListState()) } }
        onNodeWithTag(EVENTS_LIST_TAG).performScrollToIndex(120)
        val reading = state.rows[120].key

        state = EventsFixtures.ready(
            listOf(Fixtures.event("OOMKilling", EventsHarness.otherPod, EventType.WARNING, key = "new")) + events,
            grouped = false,
        )
        waitForIdle()

        onNodeWithTag(eventRowTag(reading)).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(eventRowTag("new")).fetchSemanticsNodes().size, "the new event is above, off screen")
    }

    @Test
    fun scrollSurvivesRecreation() = uiTest(mediumLight) {
        val restoration = RecreationTester(this)
        val state = EventsFixtures.ready(EventsHarness.many(300), grouped = false)
        restoration.setContent { Themed(mediumLight) { EventsScreen(state, onIntent = {}, listState = rememberLazyListState()) } }
        onNodeWithTag(EVENTS_LIST_TAG).performScrollToIndex(200)

        restoration.recreate()

        onNodeWithTag(eventRowTag(state.rows[200].key)).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(eventRowTag(state.rows[0].key)).fetchSemanticsNodes().size)
    }

    @Test
    fun expandedShowsATable() = uiTest(expandedLight) {
        setContent { Themed(expandedLight) { EventsScreen(EventsFixtures.ready(), onIntent = {}) } }
        onNode(hasText("Last seen")).assertIsDisplayed()
        onNode(hasText("Readiness probe failed", substring = true)).assertIsDisplayed()
    }

    /** After a namespace switch the old events hold the page, dimmed and inert, until the new ones arrive. */
    @Test
    fun aNamespaceSwitchKeepsTheOldEventsDimmedUntilTheNewOnesArrive() = uiTest(compactLight) {
        val intents = mutableListOf<EventsIntent>()
        val previous = EventsFixtures.ready()
        var state by mutableStateOf(EventsFixtures.state(EventsState.Syncing).copy(scope = NamespaceScope.Named("kube-system")))
        setContent { Themed(compactLight) { EventsScreen(state, onIntent = { intents += it }, previous = previous) } }

        onNodeWithTag(EVENTS_STALE_TAG, useUnmergedTree = true).assertExists()
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading events in kube-system")))
            .performClick()
        assertEquals(emptyList(), intents, "a stale row took a tap")

        state = EventsFixtures.ready()
        waitForIdle()
        onNodeWithTag(EVENTS_LIST_TAG).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(EVENTS_STALE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** Faded events never stand without the sign that says why: the bar does not wait its 400 ms over them. */
    @Test
    fun theBarRunsOverTheOldEventsFromTheirFirstFrame() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(EventsFixtures.state(EventsState.Syncing).copy(scope = NamespaceScope.Named("kube-system")))
        setContent {
            Themed(compactLight) {
                CompositionLocalProvider(LocalActivityTiming provides ActivityTiming.Default) {
                    EventsScreen(state, onIntent = {}, previous = EventsFixtures.ready())
                }
            }
        }
        repeat(40) {
            onNodeWithTag(EVENTS_STALE_TAG, useUnmergedTree = true).assertExists()
            assertEquals(1, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size, "no bar after ${it * 16} ms")
            mainClock.advanceTimeBy(16)
        }
        state = EventsFixtures.ready()
        mainClock.advanceTimeBy(1_000)
        assertEquals(0, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size)
    }

    /** The bar stays for its minimum time over the answer, and must not say then what the placeholders said before. */
    @Test
    fun theFirstLoadIsAnnouncedOnce() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(EventsFixtures.state(EventsState.Syncing))
        setContent { ThemedInRealTime(compactLight) { EventsScreen(state, onIntent = {}) } }
        assertLoadingIsSaidOnce("Loading events in shop", from = EVENTS_SKELETON_TAG) { state = EventsFixtures.ready() }
    }

    @Test
    fun aNamespaceSwitchIsAnnouncedOnce() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(EventsFixtures.state(EventsState.Syncing).copy(scope = NamespaceScope.Named("kube-system")))
        setContent { ThemedInRealTime(compactLight) { EventsScreen(state, onIntent = {}, previous = EventsFixtures.ready()) } }
        val answer = EventsFixtures.ready().copy(scope = NamespaceScope.Named("kube-system"))
        assertLoadingIsSaidOnce("Loading events in kube-system", from = STALE_CONTENT_TAG) { state = answer }
    }

    @Test
    fun retryKeepsTheFailureInPlaceWithABusyButton() = uiTest(compactLight) {
        var state by mutableStateOf(EventsFixtures.failed())
        setContent { Themed(compactLight) { EventsScreen(state, onIntent = {}) } }

        onNodeWithText("Retry").performClick()
        state = EventsFixtures.state(EventsState.Syncing)
        waitForIdle()

        onNodeWithText("etcdserver", substring = true).assertExists()
        onNodeWithTag(BUTTON_PROGRESS_TAG, useUnmergedTree = true).assertExists()
        assertEquals(0, onAllNodesWithTag(EVENTS_SKELETON_TAG).fetchSemanticsNodes().size)
    }

    /**
     * The command next to a 403 is for the cluster admin and asks for the subject the list was denied to. Without a known
     * subject, or with one that is not a plain word, the permission stands alone (spec, "RBAC-aware UI").
     */
    @Test
    fun aForbiddenListOffersTheAdminsCommandOnlyWhenTheSubjectIsKnownAndPlain() = uiTest(compactLight) {
        val copied = mutableListOf<String>()
        var state by mutableStateOf(EventsFixtures.forbidden())
        setContent { Themed(compactLight) { EventsScreen(state, onIntent = {}, onCopy = { copied += it }) } }

        val command = "kubectl auth can-i list events -n shop --as=ada@example.com --as-group=platform"
        onNodeWithText(command).assertIsDisplayed()
        onNodeWithText("Copy check for admin").performClick()
        assertEquals(listOf(command), copied)

        for (subject in listOf(null, AccessSubject("ada; id", listOf("system:authenticated")), Fixtures.ada.copy(groups = listOf("a b")))) {
            state = EventsFixtures.forbidden(subject)
            waitForIdle()
            onNode(hasText("list on events in namespace shop", substring = true)).assertIsDisplayed()
            onNodeWithText("Copy check for admin").assertDoesNotExist()
            assertEquals(0, onAllNodes(hasText("kubectl", substring = true)).fetchSemanticsNodes().size, "$subject")
        }
    }
}
