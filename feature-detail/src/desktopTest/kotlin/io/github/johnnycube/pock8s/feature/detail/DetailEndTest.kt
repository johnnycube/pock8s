package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDocument
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlViewer
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import io.github.johnnycube.pock8s.ui.testing.endOf
import io.github.johnnycube.pock8s.ui.testing.forEveryCase
import kotlin.test.Test
import kotlin.test.assertEquals

/** The end of a detail can be reached, whatever the system draws over the window's bottom. */
@OptIn(ExperimentalTestApi::class)
class DetailEndTest {
    private val document = YamlDocument.parse((1..200).joinToString("\n") { "key-$it: value" })

    @Test
    fun theLastLineOfTheYamlScrollsClearOfAFloatingTaskbar() = assertRoomForTheTaskbar(hasTestTag(YAML_LIST_TAG)) {
        YamlViewer(document, onCopy = {})
    }

    @Test
    fun theOverviewScrollsClearOfAFloatingTaskbar() {
        val overview = DetailFixtures.deploymentOverview()
        assertRoomForTheTaskbar(hasTestTag(OVERVIEW_TAG), margin = 12.dp) { DetailScreen(overview, onIntent = {}) }
    }

    private fun manyContainers() = DetailFixtures.podOverview(DetailTab.CONTAINERS).let { state ->
        state.copy(containers = (1..20).map { state.containers.first().copy(name = "app-$it") })
    }

    private fun manyEvents() = DetailFixtures.podEvents().let { state ->
        val group = (state.events as EventsTabState.Ready).groups.first()
        state.copy(events = EventsTabState.Ready((1..20).map { group.copy(reason = "Reason$it") }))
    }

    @Test
    fun theLastContainerScrollsClearOfAFloatingTaskbar() {
        val containers = manyContainers()
        assertRoomForTheTaskbar(hasScrollToIndexAction(), margin = 16.dp) { DetailScreen(containers, onIntent = {}) }
    }

    @Test
    fun theLastEventScrollsClearOfAFloatingTaskbar() {
        val events = manyEvents()
        assertRoomForTheTaskbar(hasScrollToIndexAction(), margin = 8.dp) { DetailScreen(events, onIntent = {}) }
    }

    /**
     * The detail beside a list has no field of its own there, but the keyboard that the list's filter opens covers both. The pane
     * ends above the activity panel, and is not raised by the panel's height once more.
     */
    @Test
    fun everyTabBesideAListEndsAboveTheKeyboardOfItsFilter() = forEveryCase(
        DetailFixtures.deploymentOverview() to 12.dp,
        manyContainers() to 16.dp,
        manyEvents() to 8.dp,
        DetailFixtures.deploymentYaml() to 0.dp,
        name = { (state, _) -> "${state.tab}" },
    ) { (state, margin) ->
        ScreenshotMatrix.renderWindow(1280, 800, content = {
            Row {
                Spacer(Modifier.width(700.dp))
                Column {
                    Box(Modifier.weight(1f)) { DetailScreen(state, onIntent = {}, keyboard = WindowInsets(bottom = 400.dp)) }
                    Spacer(Modifier.height(80.dp))
                }
            }
        }) {
            val end = endOf(hasScrollToIndexAction())
            assertEquals(400.dp, end.list, "the tab ${state.tab} stands on the keyboard")
            assertEquals(400.dp - margin, end.row, "no room on ${state.tab} for a taskbar that the keyboard covers")
        }
    }

    /** With the keyboard open for the search the last lines lay under it, however far one scrolled. */
    @Test
    fun theLastLineOfTheYamlScrollsAboveTheKeyboard() = forEveryCase(1280 to 800, 400 to 860) { (width, height) ->
        ScreenshotMatrix.renderWindow(width, height, content = {
            YamlViewer(document, onCopy = {}, keyboard = WindowInsets(bottom = 400.dp))
        }) {
            val end = endOf(hasTestTag(YAML_LIST_TAG))
            assertEquals((height - 400).dp, end.list, "the text stands on the keyboard")
            assertEquals((height - 400).dp, end.row, "no room for a taskbar that the keyboard covers")
            onNodeWithTag(YAML_SEARCH_TAG).assertIsDisplayed()
        }
    }
}
