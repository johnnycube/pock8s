package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Where a list stands when its order changes. A lazy list keeps the row it shows first, wherever that row goes; a list
 * nobody has scrolled shows its top instead, and so does one the user has just sorted.
 */
@OptIn(ExperimentalTestApi::class)
class ListTopTest {
    private var state by mutableStateOf(ListFixtures.manyByName())
    private val listState = LazyListState()

    private fun test(variant: ScreenshotVariant = compactLight, block: DesktopComposeUiTest.() -> Unit) = uiTest(variant) {
        setContent {
            Themed(variant) {
                ResourceListScreen(
                    state,
                    onIntent = {
                        if (it is ListIntent.SortBy && it.key == SortKey.Cpu) {
                            state = ListFixtures.manyByCpu(descending = state.sort.key != SortKey.Cpu || !state.sort.descending)
                        }
                    },
                    listState = listState,
                )
            }
        }
        block()
    }

    /** An order that never came, asked for before, does not make a later one the user's. */
    @Test
    fun aSortNobodyAskedForKeepsAScrolledListsPlace() = test {
        onNodeWithText("Sort: Name").performClick()
        onNode(hasText("Age") and hasClickAction()).performClick()
        onNodeWithTag(LIST_TAG).performScrollToIndex(20)
        waitForIdle()
        val reading = state.rows[listState.firstVisibleItemIndex].key
        state = ListFixtures.manyByCpu()
        waitForIdle()
        assertEquals(reading, state.rows[listState.firstVisibleItemIndex].key)
    }

    private fun DesktopComposeUiTest.assertTop() {
        waitForIdle()
        assertEquals(0 to 0, listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
        onNodeWithTag(rowTag(state.rows.first().key)).assertIsDisplayed()
    }

    @Test
    fun aNewSortShowsTheTop() = test {
        onNodeWithText("Sort: Name").performClick()
        onNode(hasText("CPU") and hasClickAction()).performClick()
        assertTop()
    }

    @Test
    fun aNewSortShowsTheTopOfAScrolledListTooAndSoDoesTheOtherDirection() = test(expandedDark) {
        repeat(2) {
            onNodeWithTag(LIST_TAG).performScrollToIndex(30)
            onNode(hasText("CPU") and hasClickAction()).performClick()
            assertTop()
        }
    }

    /** A list sorted by CPU is by name until its first usage values are in, which come before or after its rows. */
    @Test
    fun theFirstUsageValuesOfAListNobodyScrolledShowItsTop() = test {
        state = ListFixtures.manyByCpu()
        assertTop()
    }

    @Test
    fun laterValuesKeepAnUnscrolledListAtItsTop() = test {
        state = ListFixtures.manyByCpu()
        waitForIdle()
        state = state.copy(rows = state.rows.drop(1).take(20) + state.rows.first() + state.rows.drop(21))
        assertTop()
    }

    @Test
    fun aScrolledListKeepsItsPlaceWhenTheValuesArrive() = test {
        onNodeWithTag(LIST_TAG).performScrollToIndex(20)
        waitForIdle()
        val reading = state.rows[listState.firstVisibleItemIndex].key
        state = ListFixtures.manyByCpu()
        waitForIdle()
        assertEquals(reading, state.rows[listState.firstVisibleItemIndex].key)
    }
}
