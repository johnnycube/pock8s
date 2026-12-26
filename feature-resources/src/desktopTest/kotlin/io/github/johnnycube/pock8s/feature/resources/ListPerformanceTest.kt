package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

/**
 * A budget check, not a frame-time measurement: 60 fps can only be measured on a device. Here a 5,000-row list must
 * compose and scroll through in steps without work proportional to the row count. It asserts what does not depend on
 * the machine's speed (see [Budget]): the lazy list composes the rows on screen only, and the jumps cost about what the
 * same jumps through 250 rows cost.
 */
@OptIn(ExperimentalTestApi::class)
class ListPerformanceTest {
    @Test
    fun fiveThousandRowsScrollWithinBudget() = uiTest(expandedDark) {
        val small = ListFixtures.ready(ListHarness.manyPods(250))
        val state = ListFixtures.ready(ListHarness.manyPods(5_000))
        var shown by mutableStateOf(small)
        setContent { Themed(expandedDark) { ResourceListScreen(shown, onIntent = {}) } }
        waitForIdle()

        fun measure(target: ResourceListState): Budget.Cost {
            shown = target
            waitForIdle()
            assertComposesOnScreenOnly("row:", target.rows.size)
            onNodeWithTag(LIST_TAG).performScrollToIndex(0)
            return Budget.cost { for (index in Budget.stops(target.rows.size)) onNodeWithTag(LIST_TAG).performScrollToIndex(index) }
        }
        Budget.assertScalesLikeReference("jumps through 5,000 rows", { measure(small) }, { measure(state) }, maxRatio = 1.5)
        onNodeWithTag(rowTag(state.rows.last().key)).assertIsDisplayed()
    }
}
