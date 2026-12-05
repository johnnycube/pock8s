package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The two targets of a row (spec, "Row interaction"): body drills, the trailing 48dp zone opens the detail, long press
 * and right click open the sheet. Clicks land at real positions, so the test checks the geometry, not only callbacks.
 */
@OptIn(ExperimentalTestApi::class)
class RowInteractionTest {
    private val intents = mutableListOf<ListIntent>()

    private fun SemanticsNodeInteraction.clickBody() = performTouchInput { click(Offset(60f, centerY)) }

    private fun SemanticsNodeInteraction.clickInfoZone() = performTouchInput { click(Offset(width - 24f, centerY)) }

    @Test
    fun bodyDrillsAndInfoZoneOpensTheDetailOnPhones() = runDesktopComposeUiTest(WindowSize.COMPACT.width, WindowSize.COMPACT.height) {
        val state = ListFixtures.ready()
        val key = state.rows.first().key
        setContent { TestTheme(dark = false) { ResourceListScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(rowTag(key)).clickBody()
        onNodeWithTag(rowTag(key)).clickInfoZone()

        assertEquals(listOf(ListIntent.Drill(key), ListIntent.OpenDetail(key)), intents.filterNot { it is ListIntent.HoldOrder })
    }

    @Test
    fun longPressAndRightClickOpenTheSheetAndNeverSelect() = runDesktopComposeUiTest(WindowSize.COMPACT.width, WindowSize.COMPACT.height) {
        val state = ListFixtures.ready()
        val key = state.rows.first().key
        setContent { TestTheme(dark = false) { ResourceListScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(rowTag(key)).performTouchInput { longClick(Offset(60f, centerY)) }
        onNodeWithTag(rowTag(key)).performMouseInput { rightClick(Offset(60f, 20f)) }

        assertEquals(listOf(ListIntent.ShowActions(key), ListIntent.ShowActions(key)), intents.filterNot { it is ListIntent.HoldOrder })
    }

    @Test
    fun leafRowsAreOneTargetThatOpensTheDetail() = runDesktopComposeUiTest(WindowSize.COMPACT.width, WindowSize.COMPACT.height) {
        val state = ListFixtures.ready(drills = false)
        val key = state.rows.first().key
        setContent { TestTheme(dark = false) { ResourceListScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(rowTag(key)).clickBody()
        onNodeWithTag(rowTag(key)).clickInfoZone()

        assertEquals(listOf(ListIntent.OpenDetail(key), ListIntent.OpenDetail(key)), intents.filterNot { it is ListIntent.HoldOrder })
    }

    @Test
    fun onTabletsTheInfoZoneSelectsAndTheDetailSitsBesideTheList() = runDesktopComposeUiTest(
        WindowSize.MEDIUM.width,
        WindowSize.MEDIUM.height,
    ) {
        val state = ListFixtures.ready()
        val row = state.rows[1]
        var selection by mutableStateOf<ObjectRef?>(null)
        setContent {
            TestTheme(dark = false) {
                ResourceListScreen(
                    state,
                    onIntent = { intents += it },
                    selection = selection,
                    onSelect = { selection = it },
                    detailPane = ListFixtures.stubDetail,
                )
            }
        }

        onNodeWithTag(rowTag(row.key)).clickInfoZone()
        assertEquals(row.ref, selection)
        onNodeWithText(row.ref.label).assertIsDisplayed()
        val list = onNodeWithTag(LIST_PANE_TAG).fetchSemanticsNode().boundsInRoot
        val pane = onNodeWithTag(DETAIL_PANE_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(pane.left >= list.right, "the detail sits beside the list, not over it")

        onNodeWithTag(rowTag(row.key)).clickBody()
        assertEquals(listOf(ListIntent.Drill(row.key)), intents.filterNot { it is ListIntent.HoldOrder }, "the body still drills")
    }

    @Test
    fun onPhonesThereIsNoPaneEvenWhenTheAppProvidesOne() = runDesktopComposeUiTest(WindowSize.COMPACT.width, WindowSize.COMPACT.height) {
        val state = ListFixtures.ready()
        setContent {
            TestTheme(dark = false) { ResourceListScreen(state, onIntent = { intents += it }, detailPane = ListFixtures.stubDetail) }
        }

        onNodeWithTag(rowTag(state.rows.first().key)).clickInfoZone()

        assertEquals(ListIntent.OpenDetail(state.rows.first().key), intents.last { it !is ListIntent.HoldOrder })
        assertEquals(0, onAllNodesWithTagCount(DETAIL_PANE_TAG))
    }

    @Test
    fun screenReadersGetOneStopPerRowWithNamedActions() = runDesktopComposeUiTest(WindowSize.COMPACT.width, WindowSize.COMPACT.height) {
        val state = ListFixtures.ready()
        setContent { TestTheme(dark = false) { ResourceListScreen(state, onIntent = { intents += it }) } }

        val node = onNodeWithTag(rowTag(state.rows.first().key)).fetchSemanticsNode()
        val actions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }
        assertEquals(listOf("Open details", "Show actions"), actions)
        assertEquals("show containers", node.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(null, node.config.getOrNull(SemanticsProperties.Role))
    }

    @Test
    fun writeActionsAreVisibleButDisabledWithTheReason() = runDesktopComposeUiTest(WindowSize.COMPACT.width, WindowSize.COMPACT.height) {
        setContent { TestTheme(dark = false) { ResourceListScreen(ListFixtures.withSheet(), onIntent = { intents += it }) } }

        for (verb in listOf("Restart", "Scale", "Edit", "Delete")) {
            onNode(hasText(verb) and stateContains("Not in this release (read-only)")).assertIsNotEnabled()
        }
        onNode(hasText("Delete") and stateContains("needs delete on deployments.apps in namespace shop"))
            .assertIsNotEnabled()
        onNodeWithText("Pods").performTouchInput { click() }
        assertEquals(ListIntent.Read(ListFixtures.withSheet().sheet!!.row.key, ReadAction.DRILL), intents.last())
    }

    private fun stateContains(text: String) = SemanticsMatcher("state description contains '$text'") { node ->
        node.config.getOrNull(SemanticsProperties.StateDescription)?.contains(text) == true
    }

    private fun androidx.compose.ui.test.ComposeUiTest.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
