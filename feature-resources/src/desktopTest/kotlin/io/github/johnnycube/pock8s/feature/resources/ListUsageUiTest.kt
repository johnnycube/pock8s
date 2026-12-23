package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals

/** The usage on the pod list (M7-3): said in words, empty for a pod without a value, a note when there is none at all. */
@OptIn(ExperimentalTestApi::class)
class ListUsageUiTest {
    @Test
    fun aRowSaysItsUsageInWordsAndAPodWithoutAValueShowsNone() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            ListFixtures.Screen(ListFixtures.podsWithUsage(), withPane = false)
        }) {
            val cells = onAllNodesWithTag(USAGE_CELL_TAG, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(7, cells.size, "eight pods, one without a value")
            assertEquals(
                "CPU 37m, memory 122Mi",
                cells.first().config.getOrNull(SemanticsProperties.ContentDescription)?.single(),
            )
            onNodeWithTag(USAGE_NOTE_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun anUnavailableApiIsANoteAndNoValues() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = {
            ListFixtures.Screen(ListFixtures.podsUsageUnavailable(), withPane = false)
        }) {
            onNodeWithTag(USAGE_NOTE_TAG).assertExists()
            val cells = onAllNodesWithTag(USAGE_CELL_TAG, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(16, cells.size, "two empty cells a row in the table")
            cells.forEach {
                assertEquals(listOf(), it.config.getOrNull(SemanticsProperties.Text)?.map { text -> text.text }?.filter(String::isNotEmpty))
            }
        }
    }
}
