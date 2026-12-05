package io.github.johnnycube.pock8s.feature.events

import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import kotlin.test.Test

/** Every event stream state at compact, medium and expanded width in light and dark (CONTRIBUTING.md, testing rules). */
class EventsScreenshotTest {
    @Test
    fun grouped() = screenshotMatrix("events_grouped") { EventsScreen(EventsFixtures.ready(), onIntent = {}) }

    @Test
    fun ungrouped() = screenshotMatrix("events_stream") { EventsScreen(EventsFixtures.ready(grouped = false), onIntent = {}) }

    @Test
    fun warningsOnly() = screenshotMatrix("events_warnings") { EventsScreen(EventsFixtures.ready(warningsOnly = true), onIntent = {}) }

    @Test
    fun noWarnings() = screenshotMatrix("events_filtered_empty", sizes = listOf(WindowSize.COMPACT, WindowSize.EXPANDED)) {
        EventsScreen(EventsFixtures.ready(EventsHarness.stream.filter { it.type == EventType.NORMAL }, warningsOnly = true), onIntent = {})
    }

    @Test
    fun syncing() = screenshotMatrix("events_syncing", sizes = listOf(WindowSize.COMPACT)) {
        EventsScreen(EventsFixtures.state(EventsState.Syncing), onIntent = {})
    }

    @Test
    fun empty() = screenshotMatrix("events_empty", sizes = listOf(WindowSize.COMPACT, WindowSize.EXPANDED)) {
        EventsScreen(EventsFixtures.ready(emptyList()), onIntent = {})
    }

    @Test
    fun unreachable() = screenshotMatrix("events_unreachable") { EventsScreen(EventsFixtures.unreachable(), onIntent = {}) }

    @Test
    fun forbidden() = screenshotMatrix("events_forbidden") { EventsScreen(EventsFixtures.forbidden(), onIntent = {}) }

    @Test
    fun failed() = screenshotMatrix("events_failed", sizes = listOf(WindowSize.COMPACT, WindowSize.EXPANDED)) {
        EventsScreen(EventsFixtures.failed(), onIntent = {})
    }
}
