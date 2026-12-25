package io.github.johnnycube.pock8s.feature.access

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.ui.activity.STALE_CONTENT_TAG
import io.github.johnnycube.pock8s.ui.testing.AtPhoneDensity
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.assertFadedWhileLoading
import kotlin.test.Test

/**
 * The rules stay on screen while a Refresh runs, faded on purpose and below 4.5:1: they are about to be replaced and must
 * not pass for the answer that was asked for, they take no tap and no focus, and the bar and a screen reader say that the
 * new ones load ([assertFadedWhileLoading]). Measured as drawn, in every theme.
 */
@OptIn(ExperimentalTestApi::class)
class AccessContrastTest {
    @Test
    fun theRulesAreFadedUnderTheBarWhileTheyAreRefreshed() {
        for (theme in ScreenshotTheme.entries) {
            for (size in listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
                runDesktopComposeUiTest(width = size.width * 3, height = size.height * 3, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                    setContent {
                        AtPhoneDensity {
                            Themed(ScreenshotVariant(size, theme)) {
                                AccessScreen(AccessFixtures.refreshing(), onIntent = {})
                            }
                        }
                    }
                    assertFadedWhileLoading(theme, hasTestTag(STALE_CONTENT_TAG), "Loading your access in shop")
                }
            }
        }
    }
}
