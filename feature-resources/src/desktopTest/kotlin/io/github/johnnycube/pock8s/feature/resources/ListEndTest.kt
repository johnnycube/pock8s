package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import io.github.johnnycube.pock8s.ui.testing.endOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The last rows of a list can be reached, whatever the system draws over the window's bottom. */
@OptIn(ExperimentalTestApi::class)
class ListEndTest {
    private val list = hasTestTag(LIST_TAG)

    @Test
    fun theLastRowScrollsClearOfAFloatingTaskbar() = assertRoomForTheTaskbar(list) {
        ListFixtures.Screen(ListFixtures.manyByName(), withPane = false)
    }

    /** With the keyboard open for the filter the last rows lay under it, however far one scrolled. */
    @Test
    fun theLastRowScrollsAboveTheKeyboard() = listOf(1280 to 800, 400 to 860).forEach { (width, height) ->
        ScreenshotMatrix.renderWindow(width, height, content = {
            ResourceListScreen(ListFixtures.manyByName(), onIntent = {}, keyboard = WindowInsets(bottom = 400.dp))
        }) {
            val end = endOf(list)
            val keyboard = (height - 400).dp
            assertEquals(keyboard, end.list, "the list stands on the keyboard")
            assertEquals(keyboard, end.row, "no room for a taskbar that the keyboard covers")
            onNodeWithTag(FILTER_FIELD_TAG).assertIsDisplayed()
        }
    }

    /** A filter that matches nothing says so while it is typed. */
    @Test
    fun theButtonOfAnEmptyResultStandsAboveTheKeyboard() {
        val state = ListFixtures.ready().copy(rows = emptyList())
        ScreenshotMatrix.renderWindow(400, 860, content = {
            ResourceListScreen(state, onIntent = {}, keyboard = WindowInsets(bottom = 400.dp))
        }) {
            val button = onNodeWithText("Clear filters").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(button.bottom <= 460.dp, "the button ends at ${button.bottom}")
        }
    }
}
