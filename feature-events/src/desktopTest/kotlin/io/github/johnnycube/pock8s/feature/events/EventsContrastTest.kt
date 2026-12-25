package io.github.johnnycube.pock8s.feature.events

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.ui.testing.AtPhoneDensity
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.assertFadedWhileLoading
import kotlin.test.Test

/**
 * After a namespace switch the events of the one before stay until the new ones come, faded on purpose and below 4.5:1:
 * they are about to be replaced and must not pass for those of the new namespace, they take no tap and no focus, and the
 * bar and a screen reader say that the new ones load ([assertFadedWhileLoading]). Measured as drawn, in every theme.
 */
@OptIn(ExperimentalTestApi::class)
class EventsContrastTest {
    @Test
    fun theEventsOfTheNamespaceBeforeAreFadedUnderTheBar() {
        for (theme in ScreenshotTheme.entries) {
            for (size in listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
                runDesktopComposeUiTest(width = size.width * 3, height = size.height * 3, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                    setContent {
                        AtPhoneDensity {
                            Themed(ScreenshotVariant(size, theme)) {
                                EventsScreen(
                                    EventsFixtures.state(EventsState.Syncing).copy(scope = NamespaceScope.Named("kube-system")),
                                    onIntent = {},
                                    previous = EventsFixtures.ready(),
                                )
                            }
                        }
                    }
                    assertFadedWhileLoading(theme, hasTestTag(EVENTS_STALE_TAG), "Loading events in kube-system")
                }
            }
        }
    }
}
