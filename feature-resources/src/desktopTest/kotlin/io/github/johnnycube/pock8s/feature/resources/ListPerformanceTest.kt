package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * A budget check, not a frame-time measurement: M9-2 measures 60 fps on a device. Here a 5,000-row list must compose
 * and scroll through in steps without work proportional to the row count.
 */
@OptIn(ExperimentalTestApi::class)
class ListPerformanceTest {
    @Test
    fun fiveThousandRowsScrollWithinBudget() = runDesktopComposeUiTest(WindowSize.EXPANDED.width, WindowSize.EXPANDED.height) {
        val state = ListFixtures.ready(ListHarness.manyPods(5_000))
        setContent { TestTheme(dark = true) { ResourceListScreen(state, onIntent = {}) } }
        waitForIdle()

        val elapsed = measureTime {
            for (index in 0 until 5_000 step 250) onNodeWithTag(LIST_TAG).performScrollToIndex(index)
            onNodeWithTag(LIST_TAG).performScrollToIndex(4_999)
        }

        onNodeWithTag(rowTag(state.rows.last().key)).assertIsDisplayed()
        assertTrue(elapsed < 5.seconds, "21 jumps through 5,000 rows took $elapsed")
    }
}
