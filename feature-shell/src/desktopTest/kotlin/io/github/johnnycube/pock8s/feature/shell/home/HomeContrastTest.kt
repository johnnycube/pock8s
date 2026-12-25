package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.ui.testing.AtPhoneDensity
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TEXT_CONTRAST
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.drawnTextContrasts
import kotlin.test.Test
import kotlin.test.assertTrue

/** A row known from a cluster that did not answer is still readable, and says so in words. Measured as drawn. */
@OptIn(ExperimentalTestApi::class)
class HomeContrastTest {
    private val shell = HomeSamples.shell()

    @Test
    fun aRowOfAClusterThatDidNotAnswerIsReadable() {
        val feed = HomeSamples.mixed.feed
        val stale = HomeTags.attention(feed)[feed.indexOfFirst { it.stale }]
        for (theme in ScreenshotTheme.entries) {
            for (size in listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
                runDesktopComposeUiTest(width = size.width * 3, height = size.height * 3, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                    setContent {
                        AtPhoneDensity {
                            Themed(ScreenshotVariant(size, theme)) {
                                HomeScreen(shell.clusters, true, {}, home = HomeSamples.mixed, onHomeIntent = {})
                            }
                        }
                    }
                    val lines = drawnTextContrasts(hasTestTag(stale))
                    assertTrue(lines.keys.any { "as of 14m ago" in it }, "says as of when: ${lines.keys}")
                    val faint = lines.filterValues { it < TEXT_CONTRAST }
                    assertTrue(faint.isEmpty(), "$theme, $size: below $TEXT_CONTRAST:1: $faint")
                }
            }
        }
    }
}
