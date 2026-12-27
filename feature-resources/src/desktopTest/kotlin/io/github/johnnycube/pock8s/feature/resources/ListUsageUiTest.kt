package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The usage on the pod list: said in words, empty for a pod without a value, a note when there is none at all. */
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
                "CPU 37 millicores, memory 122 mebibytes",
                cells.first().config.getOrNull(SemanticsProperties.ContentDescription)?.single(),
            )
            onNodeWithTag(USAGE_NOTE_TAG).assertDoesNotExist()
        }
    }

    /** Failing could only say 0 of events; the other lists have both. */
    @Test
    fun aListOfEventsOffersTheWarningsOnly() {
        for ((table, chips) in listOf(
            Fixtures.eventTable("pulled" to "Normal", "backoff" to "Warning") to listOf("Warnings 1"),
            ListFixtures.pods to listOf("Failing", "Warnings"),
        )) {
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
                ListFixtures.Screen(ListFixtures.ready(table), withPane = false)
            }) {
                chips.forEach { onNode(hasText(it, substring = true) and hasClickAction()).assertExists(it) }
                if (chips.size == 1) onNode(hasText("Failing", substring = true) and hasClickAction()).assertDoesNotExist()
            }
        }
    }

    @Test
    fun theUsageHeadersSortAndSayHowTheListIsSorted() {
        val intents = mutableListOf<ListIntent>()
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = {
            ListFixtures.Screen(ListFixtures.podsByCpu(), withPane = false, onIntent = { intents += it })
        }) {
            onNode(hasText("CPU") and hasClickAction()).assert(hasStateDescription("descending"))
            onNode(hasText("Memory") and hasClickAction()).assert(hasStateDescription("not sorted")).performClick()
        }
        assertEquals(listOf<ListIntent>(ListIntent.SortBy(SortKey.Memory)), intents.filterIsInstance<ListIntent.SortBy>())
    }

    @Test
    fun aPhoneOffersTheUsageInItsSortMenuOnlyWhereThereIsAny() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            ListFixtures.Screen(ListFixtures.podsByCpu(), withPane = false)
        }) {
            onNodeWithText("Sort: CPU").performClick()
            onNodeWithText("Memory").assertExists()
        }
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            ListFixtures.Screen(ListFixtures.ready(), withPane = false)
        }) {
            onNodeWithText("Sort: Name").performClick()
            onNodeWithText("Memory").assertDoesNotExist()
        }
    }

    @Test
    fun anUnavailableApiIsANoteAndNoValues() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = {
            ListFixtures.Screen(ListFixtures.podsUsageUnavailable(), withPane = false)
        }) {
            // In a list a screen reader puts a full stop of its own behind each item.
            val note = onNodeWithTag(USAGE_NOTE_TAG).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
            assertTrue(note.isNotEmpty() && !note.endsWith("."), note)
            val cells = onAllNodesWithTag(USAGE_CELL_TAG, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(16, cells.size, "two empty cells a row in the table")
            onNodeWithText("CPU").assertExists()
            onNode(hasText("CPU") and hasClickAction()).assertDoesNotExist()
            cells.forEach {
                assertEquals(listOf(), it.config.getOrNull(SemanticsProperties.Text)?.map { text -> text.text }?.filter(String::isNotEmpty))
            }
        }
    }

    /** A header that cannot sort says why to a screen reader. */
    @Test
    fun aUsageHeaderWithoutValuesSaysWhyItDoesNotSort() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = {
            ListFixtures.Screen(ListFixtures.podsUsageUnavailable(), withPane = false)
        }) {
            for (header in listOf("CPU", "Memory")) {
                onNode(hasText(header) and hasStateDescription("cannot sort, there are no usage values")).assertExists(header)
            }
        }
    }

    @Test
    fun theSortMenuMarksTheCurrentKeyAndItsDirection() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            ListFixtures.Screen(ListFixtures.podsByCpu(), withPane = false)
        }) {
            onNodeWithText("Sort: CPU").performClick()
            onNode(hasText("CPU") and hasClickAction() and hasStateDescription("current sort, descending")).assertIsSelected()
            // "Not selected" after each of the others would say nothing new.
            onNode(hasText("Memory") and hasClickAction()).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        }
    }
}
