package io.github.johnnycube.pock8s.ui.time

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class ShownForTest {
    private fun shown(manager: AccessibilityManager?): Pair<Duration, Duration> {
        var message = Duration.ZERO
        var controls = Duration.ZERO
        runDesktopComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalAccessibilityManager provides manager) {
                    message = shownFor(4.seconds, controls = false)
                    controls = shownFor(4.seconds, controls = true)
                }
            }
        }
        return message to controls
    }

    @Test
    fun shownForIsTheBaseWithoutAnAccessibilityManager() {
        assertEquals(4.seconds to 4.seconds, shown(null))
    }

    /** Android answers with the time to read for a message, and with the time to act where there is something to press. */
    @Test
    fun aMessageAndAControlEachStayAsLongAsWasAskedForThem() {
        val manager = object : AccessibilityManager {
            override fun calculateRecommendedTimeoutMillis(
                originalTimeoutMillis: Long,
                containsIcons: Boolean,
                containsText: Boolean,
                containsControls: Boolean,
            ): Long = maxOf(originalTimeoutMillis, if (containsControls) 2.minutes.inWholeMilliseconds else 30_000L)
        }
        assertEquals(30_000.milliseconds to 2.minutes, shown(manager))
    }
}
