package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.LargeRows
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.forEveryCase
import kotlin.test.Test

/** Every state of the log viewer at compact, medium and expanded width in light and dark (CONTRIBUTING.md, "Tests"). */
@OptIn(ExperimentalTestApi::class)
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

    /** The app's setting for large rows. */
    @Test
    fun largeRows() {
        ScreenshotMatrix.capture("logs-large-rows") { LargeRows { LogsScreen(LogsFixtures.lines(), onIntent = {}) } }
        ScreenshotMatrix.captureLargeFont("logs-large-rows", height = 900) { LargeRows { LogsScreen(LogsFixtures.lines(), onIntent = {}) } }
    }

    @Test
    fun filtered() = capture("logs-filtered", LogsFixtures.filtered())

    /** While the filter is typed on a phone held sideways: the title and the sources come back with the height. */
    @Test
    fun keyboardOnAPhoneHeldSideways() = forEveryCase(1f, 2f) { scale ->
        ScreenshotMatrix.captureWindow(
            "logs-sideways-keyboard",
            if (scale == 1f) "sideways" else "sideways-large-font",
            width = 923,
            height = 359,
            fontScale = scale,
            interact = {
                onNodeWithTag(LOG_FILTER_TAG).requestFocus()
                waitForIdle()
            },
        ) { LogsScreen(LogsFixtures.filtered(), onIntent = {}, keyboard = WindowInsets(bottom = 254.dp)) }
    }

    @Test
    fun paused() = capture("logs-paused", LogsFixtures.paused())

    @Test
    fun overCap() = capture("logs-over-cap", LogsFixtures.overCap())

    @Test
    fun sourcesSheet() = capture("logs-sources-sheet", LogsFixtures.sourcesSheet())

    @Test
    fun lineSheet() = capture("logs-line-sheet", LogsFixtures.lineSheet())

    /** Both sheets at the font size WCAG asks text to survive. */
    @Test
    fun sheetsLargeFont() {
        ScreenshotMatrix.captureLargeFont("logs-sources-sheet") { LogsScreen(LogsFixtures.sourcesSheet(), onIntent = {}) }
        ScreenshotMatrix.captureLargeFont("logs-line-sheet") { LogsScreen(LogsFixtures.lineSheet(), onIntent = {}) }
    }

    @Test
    fun sourceStopped() = capture("logs-source-stopped", LogsFixtures.stopped())

    @Test
    fun loading() = capture("logs-loading", LogsFixtures.loading())

    @Test
    fun reconnecting() = capture("logs-reconnecting", LogsFixtures.reconnecting())

    /** At large text the chips are wider than a phone, as without the word; the row is scrolled to the one that reconnects. */
    @Test
    fun reconnectingLargeFont() = ScreenshotMatrix.capture(
        "logs-reconnecting-large-font",
        sizes = listOf(ScreenshotSize.COMPACT),
        interact = {
            onNode(hasScrollToIndexAction() and hasAnyDescendant(hasTestTag(sourceTag(LogsFixtures.a)))).performScrollToIndex(1)
        },
    ) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
            LogsScreen(LogsFixtures.reconnecting(), onIntent = {})
        }
    }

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
    fun noPreviousBesideLines() = capture("logs-no-previous-beside", LogsFixtures.noPreviousBesideLines())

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
