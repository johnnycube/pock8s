package io.github.johnnycube.pock8s.feature.events

import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** Every event stream state at compact, medium and expanded width in light and dark (CONTRIBUTING.md, testing rules). */
class EventsScreenshotTest {
    @Test
    fun grouped() = ScreenshotMatrix.capture("events-grouped") { EventsScreen(EventsFixtures.ready(), onIntent = {}) }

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

    @Test
    fun syncing() = ScreenshotMatrix.capture("events-syncing", sizes = listOf(ScreenshotSize.COMPACT)) {
        EventsScreen(EventsFixtures.state(EventsState.Syncing), onIntent = {})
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
    fun loginRequired() = ScreenshotMatrix.capture("events-login-required", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        EventsScreen(EventsFixtures.loginRequired(), onIntent = {})
    }
}
