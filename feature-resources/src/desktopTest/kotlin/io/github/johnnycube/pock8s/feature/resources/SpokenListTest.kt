package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.assertSaysLossAndReturn
import kotlin.test.Test
import kotlin.test.assertTrue

/** What a screen reader hears of a list: words where the screen shows kubectl's short forms, which stay as they are. */
@OptIn(ExperimentalTestApi::class)
class SpokenListTest {
    private val crashing = Fixtures.podRow("api-1", state = HealthState.FAILED, reason = "CrashLoopBackOff").let { row ->
        val written = listOf("api-1", "0/1", "CrashLoopBackOff", "17 (5m31s ago)", "63m", "node-1")
        row.copy(cells = written.map { CellValue.Text(it) })
    }
    private val state = ListFixtures.ready(Fixtures.podTable(crashing))

    private fun DesktopComposeUiTest.spokenRow(): String {
        val config = onNodeWithTag(rowTag(state.rows.single().key)).fetchSemanticsNode().config
        return config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString("; ")
    }

    @Test
    fun aRowOnAPhoneIsSpokenInWords() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = {}) } }
        val spoken = spokenRow()
        for (words in listOf("17 restarts, last 5 minutes ago", "0 of 1 ready", "age 63 minutes")) {
            assertTrue(words in spoken, "\"$words\" in \"$spoken\"")
        }
        onNode(hasText("17 (5m31s ago)", substring = true)).assertExists("the drawn text stays")
    }

    @Test
    fun aRowOfTheTableIsSpokenInWords() = uiTest(expandedLight) {
        setContent { Themed(expandedLight) { ResourceListScreen(state, onIntent = {}) } }
        val spoken = spokenRow()
        for (words in listOf("17 restarts, last 5 minutes ago", "0 of 1 ready", "age 63 minutes")) {
            assertTrue(words in spoken, "\"$words\" in \"$spoken\"")
        }
    }

    /** `5m` is five minutes in a column of dates, a part of a core in one for CPU, and a name where a namespace stands. */
    @Test
    fun onlyAColumnOfAgesIsSpokenAsOne() = listOf(compactLight, expandedLight).forEach { variant ->
        uiTest(variant) {
            val columns = listOf(TableColumn("Name", "string"), TableColumn("CPU", "string"), TableColumn("Renewed", "date"))
            val row = Fixtures.podRow("web", namespace = "2d").copy(cells = listOf("web", "587m", "63m").map { CellValue.Text(it) })
            val table = Fixtures.podTable(row).copy(columns = columns)
            val state = ListFixtures.ready(table).copy(
                columns = RowModels.columns(table, namespaces = true),
                rows = RowModels.build(table, table.rows, namespaces = true),
            )
            setContent { Themed(variant) { ResourceListScreen(state, onIntent = {}) } }
            val spoken = onNodeWithTag(rowTag(state.rows.single().key)).fetchSemanticsNode().config
                .getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString("; ")
            assertTrue("Renewed 63 minutes" in spoken, spoken)
            assertTrue("587 minutes" !in spoken && "2 days" !in spoken, spoken)
        }
    }

    @Test
    fun theTitleIsAHeading() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = {}) } }
        onNode(hasText("pods") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
    }

    /** The placeholder goes with the first letter; the name does not. */
    @Test
    fun theFilterKeepsItsNameWhileItHoldsText() = uiTest(compactLight) {
        val filtered = state.copy(filter = state.filter.copy(draft = "api"))
        setContent { Themed(compactLight) { ResourceListScreen(filtered, onIntent = {}) } }
        onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText))
            .assert(hasContentDescription("Filter: text", substring = true))
            .assert(hasText("api"))
    }

    @Test
    fun theLossOfTheClusterAndItsReturnAreSaid() {
        val live = ListFixtures.ready()
        val lost = ListFixtures.unreachable().copy(cluster = live.cluster)
        assertSaysLossAndReturn(live.cluster) { ResourceListScreen(if (it) lost else live, onIntent = {}) }
    }
}
