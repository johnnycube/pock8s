package io.github.johnnycube.pock8s.feature.events

import androidx.compose.ui.test.onNodeWithText
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.standsOnOneLine
import kotlin.test.Test
import kotlin.test.assertTrue

/** Every event stream state at compact, medium and expanded width in light and dark (CONTRIBUTING.md, "Tests"). */
class EventsScreenshotTest {
    @Test
    fun grouped() = ScreenshotMatrix.capture("events-grouped") { EventsScreen(EventsFixtures.ready(), onIntent = {}) }

    /** At twice the font a group keeps its reason, its object and its count, and nothing is cut. */
    @Test
    fun groupedLargeFont() = ScreenshotMatrix.captureLargeFont("events-grouped", height = 1700) {
        EventsScreen(EventsFixtures.ready(), onIntent = {})
    }

    /** The switch was drawn one letter under the other beside the first one. */
    @Test
    fun theSwitchesKeepTheirWordsInLargeText() =
        ScreenshotMatrix.renderWindow(320, 1700, fontScale = 2f, content = { EventsScreen(EventsFixtures.ready(), onIntent = {}) }) {
            assertTrue(onNodeWithText("Grouped", useUnmergedTree = true).fetchSemanticsNode().standsOnOneLine())
        }

    @Test
    fun ungrouped() = ScreenshotMatrix.capture("events-stream") { EventsScreen(EventsFixtures.ready(grouped = false), onIntent = {}) }

    @Test
    fun warningsOnly() = ScreenshotMatrix.capture("events-warnings") {
        EventsScreen(EventsFixtures.ready(warningsOnly = true), onIntent = {})
    }

    @Test
    fun noWarnings() = ScreenshotMatrix.capture("events-filtered-empty", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        EventsScreen(EventsFixtures.ready(EventsHarness.stream.filter { it.type == EventType.NORMAL }, warningsOnly = true), onIntent = {})
    }

    /** Spec, "Loading and waiting": placeholder rows in the rows' geometry under the activity bar. */
    @Test
    fun syncing() = ScreenshotMatrix.capture("events-syncing") {
        EventsScreen(EventsFixtures.state(EventsState.Syncing), onIntent = {})
    }

    /** The namespace switched from shop to kube-system: shop's events stay, dimmed, until kube-system's arrive. */
    @Test
    fun scopeChange() = ScreenshotMatrix.capture("events-scope-change", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        EventsScreen(
            EventsFixtures.state(EventsState.Syncing).copy(scope = NamespaceScope.Named("kube-system")),
            onIntent = {},
            previous = EventsFixtures.ready(),
        )
    }

    @Test
    fun empty() = ScreenshotMatrix.capture("events-empty", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        EventsScreen(EventsFixtures.ready(emptyList()), onIntent = {})
    }

    @Test
    fun unreachable() = ScreenshotMatrix.capture("events-unreachable") { EventsScreen(EventsFixtures.unreachable(), onIntent = {}) }

    @Test
    fun forbidden() = ScreenshotMatrix.capture("events-forbidden") { EventsScreen(EventsFixtures.forbidden(), onIntent = {}) }

    @Test
    fun failed() = ScreenshotMatrix.capture("events-failed", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        EventsScreen(EventsFixtures.failed(), onIntent = {})
    }

    @Test
    fun loginRequired() = ScreenshotMatrix.capture(
        "events-login-required",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
    ) {
        EventsScreen(EventsFixtures.loginRequired(), onIntent = {})
    }
}
