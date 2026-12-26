package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.johnnycube.pock8s.domain.model.ColumnSource
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the goldens cannot see: a golden lets about 2,000 pixels differ, and a word is about 400. So the words that keep
 * a status from being colour alone, and the header's marks, are asserted as nodes.
 */
@OptIn(ExperimentalTestApi::class)
class DescriptorSemanticsTest {
    private fun DesktopComposeUiTest.show(state: ResourceListState) {
        setContent { Themed(expandedLight) { ListFixtures.Screen(state, withPane = false) } }
        waitForIdle()
    }

    private fun DesktopComposeUiTest.header(name: String): SemanticsNodeInteraction = onNode(
        hasText(name) and hasClickAction() and !SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription),
    )

    private fun SemanticsNodeInteraction.stateDescription(): String =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription).orEmpty()

    /** Every descriptor status cell is its word; the row's glyph alone would be colour and shape without the condition. */
    @Test
    fun aStatusCellIsItsWord() = uiTest(expandedLight) {
        val state = ListFixtures.described()
        show(state)
        val green = state.rows.first { it.ref.name == "green" }
        val readyIndex = state.columns.indexOfLast { it.descriptor && it.name == "Ready" }
        assertEquals("False", green.cells[readyIndex])
        // The row merges its cells for a screen reader; each cell is still its own text node. The server's own Ready of
        // the same row says False too: two nodes, one per column.
        val words = onAllNodes(hasText("False") and hasAnyAncestor(hasTestTag(rowTag(green.key))), useUnmergedTree = true)
        assertEquals(2, words.fetchSemanticsNodes().size)
    }

    @Test
    fun aDescriptorHeaderSaysWhereItComesFromAndAReplacedOneByWhat() = uiTest(expandedLight) {
        show(ListFixtures.described())
        assertTrue(header("Size").stateDescription().endsWith(", Column from the descriptor"), header("Size").stateDescription())
        assertTrue(header("Synced").stateDescription().endsWith(", Column from the descriptor"))
        val replaced = onAllNodes(hasText("Ready") and hasClickAction()).fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.StateDescription).orEmpty() }
        assertEquals(1, replaced.count { it.endsWith(", Replaced by the descriptor's column Ready") }, "$replaced")
        assertEquals(1, replaced.count { it.endsWith(", Column from the descriptor") }, "$replaced")
        assertFalse(header("Age").stateDescription().contains("descriptor"), "a server column has no mark")
    }

    /** A clash that is not a replacement keeps both columns, the descriptor's told apart by its suffix. */
    @Test
    fun aClashingDescriptorColumnIsToldApartByName() = uiTest(expandedLight) {
        val table = ListFixtures.describedWidgets().let { table ->
            table.copy(
                columns = table.columns.map {
                    if (it.source == ColumnSource.SERVER &&
                        it.name == "Ready"
                    ) {
                        it.copy(priority = 0, replacedBy = null)
                    } else {
                        it
                    }
                },
            )
        }
        show(ListFixtures.ready(table, drills = false))
        header("Ready (2)").assertIsDisplayed()
        assertTrue(header("Ready (2)").stateDescription().endsWith(", Column from the descriptor"))
        header("Ready").assertIsDisplayed()
    }

    /** The replacing column's name is spoken as `UntrustedText` draws it, bidi spelled out, and capped. */
    @Test
    fun aReplacedHeadersSpokenNameIsCleanedAndCapped() = uiTest(expandedLight) {
        val evil = "Re‮ady" + "x".repeat(80)
        val table: ResourceTable = ListFixtures.describedWidgets().let { table ->
            table.copy(
                columns = table.columns.map {
                    if (it.source == ColumnSource.SERVER &&
                        it.name == "Ready"
                    ) {
                        it.copy(replacedBy = evil)
                    } else {
                        it
                    }
                },
            )
        }
        show(ListFixtures.ready(table, drills = false))
        val spoken = onAllNodes(hasClickAction()).fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.StateDescription).orEmpty() }
            .single { it.contains("Replaced by") }
        assertFalse(spoken.contains('‮'), spoken)
        assertTrue(spoken.contains("Re‹U+202E›ady"), spoken)
        assertTrue(spoken.endsWith("…"), spoken)
        assertTrue(spoken.length < 120, spoken)
    }
}
