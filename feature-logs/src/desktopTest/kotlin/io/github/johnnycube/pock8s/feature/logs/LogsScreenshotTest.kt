package io.github.johnnycube.pock8s.feature.logs

import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test

/** Every state of the log viewer at compact, medium and expanded width in light and dark (CONTRIBUTING.md, testing rules). */
class LogsScreenshotTest {
    private fun capture(name: String, state: LogsScreenState) = ScreenshotMatrix.capture(name) { LogsScreen(state, onIntent = {}) }

    @Test
    fun workload() = capture("logs-workload", LogsFixtures.lines())

    @Test
    fun container() = capture("logs-container", LogsFixtures.single(timestamps = true))

    /** The header at large text: the line count beside the target wraps in its share instead of pushing it out. */
    @Test
    fun containerLargeFont() = ScreenshotMatrix.captureLargeFont("logs-container", height = 900) {
        LogsScreen(LogsFixtures.single(), onIntent = {})
    }

    @Test
    fun filtered() = capture("logs-filtered", LogsFixtures.filtered())

    @Test
    fun paused() = capture("logs-paused", LogsFixtures.paused())

    @Test
    fun overCap() = capture("logs-over-cap", LogsFixtures.overCap())

    @Test
    fun sourcesSheet() = capture("logs-sources-sheet", LogsFixtures.sourcesSheet())

    @Test
    fun lineSheet() = capture("logs-line-sheet", LogsFixtures.lineSheet())

    @Test
    fun sourceStopped() = capture("logs-source-stopped", LogsFixtures.stopped())

    @Test
    fun loading() = capture("logs-loading", LogsFixtures.loading())

    @Test
    fun reconnecting() = capture("logs-reconnecting", LogsFixtures.reconnecting())

    @Test
    fun noLines() = capture("logs-no-lines", LogsFixtures.noLines())

    @Test
    fun noSources() = capture("logs-no-sources", LogsFixtures.noSources())

    @Test
    fun filteredEmpty() = capture("logs-filtered-empty", LogsFixtures.filteredEmpty())

    @Test
    fun emptyLog() = capture("logs-empty", LogsFixtures.emptyLog())

    @Test
    fun allHidden() = capture("logs-all-hidden", LogsFixtures.allHidden())

    @Test
    fun waiting() = capture("logs-waiting", LogsFixtures.waiting())

    @Test
    fun forbidden() = capture("logs-forbidden", LogsFixtures.forbidden())

    @Test
    fun noPrevious() = capture("logs-no-previous", LogsFixtures.noPrevious())

    @Test
    fun previousNotYet() = capture("logs-previous-not-yet", LogsFixtures.previousNotYet())

    /** The longest of the log states, at the font size WCAG asks text to survive. */
    @Test
    fun previousNotYetLargeFont() = ScreenshotMatrix.captureLargeFont("logs-previous-not-yet", height = 1400) {
        LogsScreen(LogsFixtures.previousNotYet(), onIntent = {})
    }

    @Test
    fun notRetrievable() = capture("logs-not-retrievable", LogsFixtures.notRetrievable())

    @Test
    fun connectionLost() = capture("logs-connection-lost", LogsFixtures.connectionLost())

    @Test
    fun loginRequired() = capture("logs-login-required", LogsFixtures.loginRequired())

    @Test
    fun failed() = capture("logs-failed", LogsFixtures.failed())
}
