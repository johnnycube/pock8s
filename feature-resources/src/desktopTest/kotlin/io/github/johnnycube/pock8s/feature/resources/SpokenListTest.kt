package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.announcements
import io.github.johnnycube.pock8s.ui.testing.assertSaysLossAndReturn
import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.TestTimeSource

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

    private fun DesktopComposeUiTest.words(tag: String): String {
        val config = onNodeWithTag(tag).fetchSemanticsNode().config
        val said = config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } +
            config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } +
            listOfNotNull(config.getOrNull(SemanticsProperties.StateDescription))
        return said.joinToString("; ")
    }

    /** A bare "2" or "conf" says nothing where the head of the table is a screen away. */
    @Test
    fun eachValueIsSaidWithTheNameOfItsColumn() {
        val maps = ListFixtures.ready(ListFixtures.configMaps)
        // A phone's row leaves out the node.
        val rows = listOf(
            Triple(maps, compactLight, listOf("Data 12", "age 14 days")),
            Triple(maps, expandedLight, listOf("Data 12", "age 14 days")),
            Triple(ListFixtures.ready(Fixtures.podTable(crashing)), expandedLight, listOf("Node node-1")),
        )
        for ((shown, variant, expected) in rows) {
            uiTest(variant) {
                setContent { Themed(variant) { ResourceListScreen(shown, onIntent = {}) } }
                val spoken = words(rowTag(shown.rows.first().key))
                for (each in expected) assertTrue(each in spoken, "\"$each\" in \"$spoken\"")
            }
        }
    }

    private val certificates = Fixtures.podRow("web-tls", state = HealthState.HEALTHY, reason = "Ready").let { row ->
        val columns = listOf("Name", "Ready", "Secret", "Class").map { TableColumn(it, "string") } + TableColumn("Size", "integer")
        val cells = listOf("web-tls", "True", "web-tls-cert", "<none>").map { CellValue.Text(it) } + CellValue.Integer(2)
        ListFixtures.ready(Fixtures.podTable(row.copy(cells = cells)).copy(columns = columns))
    }

    @Test
    fun aCustomResourcesPrinterColumnsAreSaidByName() = listOf(compactLight, expandedLight).forEach { variant ->
        uiTest(variant) {
            setContent { Themed(variant) { ResourceListScreen(certificates, onIntent = {}) } }
            val spoken = words(rowTag(certificates.rows.single().key))
            for (each in listOf("Ready True", "Secret web-tls-cert", "Class none")) assertTrue(each in spoken, "\"$each\" in \"$spoken\"")
            assertTrue("2 size" in spoken || "Size 2" in spoken, spoken)
            assertTrue("<none>" !in spoken.substringBefore(";"), spoken)
        }
    }

    /** Each value is cut by itself: long ones do not take the words of those after them. */
    @Test
    fun aLongValueLeavesTheWordsOfTheNext() = listOf(compactLight, expandedLight).forEach { variant ->
        uiTest(variant) {
            val names = listOf("Name", "Ready", "First", "Second", "Third", "Fourth", "Age")
            val cells = listOf("web", "True") + List(4) { "x".repeat(600) } + "63m"
            val row = Fixtures.podRow("web").copy(cells = cells.map { CellValue.Text(it) })
            val shown = ListFixtures.ready(Fixtures.podTable(row).copy(columns = names.map { TableColumn(it, "string") }))
            setContent { Themed(variant) { ResourceListScreen(shown, onIntent = {}) } }
            val spoken = words(rowTag(shown.rows.single().key))
            assertTrue("Fourth ${"x".repeat(256)} 344 more characters" in spoken, spoken)
            assertTrue("age 63 minutes" in spoken, spoken)
        }
    }

    /** The badge says the state's reason; the column that holds the same word, or the column and its value, says nothing more. */
    @Test
    fun whatTheBadgeSaysIsNotSaidAgainByItsColumn() {
        val widget = Fixtures.podRow("web", state = HealthState.HEALTHY, reason = "Ready True").copy(
            cells = listOf("web", "True", "blue").map { CellValue.Text(it) },
        )
        val widgets = Fixtures.podTable(widget).copy(columns = listOf("Name", "Ready", "Colour").map { TableColumn(it, "string") })
        for ((shown, word) in listOf(state to "CrashLoopBackOff", ListFixtures.ready(widgets) to "Ready True")) {
            uiTest(expandedLight) {
                setContent { Themed(expandedLight) { ResourceListScreen(shown, onIntent = {}) } }
                val spoken = words(rowTag(shown.rows.single().key))
                assertEquals(2, spoken.split(word).size, spoken)
            }
        }
    }

    /** Another column with the badge's word tells of something else, and a bare word does not say of which. */
    @Test
    fun onlyTheColumnTheBadgeSpeaksForIsSilent() {
        fun table(reason: String, vararg columns: Pair<String, String>): ResourceListState {
            val named = listOf("Name" to "web") + columns
            val row = Fixtures.podRow("web", state = HealthState.HEALTHY, reason = reason)
                .copy(cells = named.map { CellValue.Text(it.second) })
            return ListFixtures.ready(Fixtures.podTable(row).copy(columns = named.map { TableColumn(it.first, "string") }))
        }
        val cases = listOf(
            Triple(table("True", "Ready" to "True", "Synced" to "True"), "Synced True", "Ready True"),
            Triple(table("Running", "Status" to "Running", "Phase" to "Running"), "Phase Running", "Status Running"),
            // The reason names its column, which is not the first with the word.
            Triple(table("Synced True", "Note" to "Synced True", "Synced" to "True"), "Note Synced True", null),
        )
        for ((shown, said, silent) in cases) {
            uiTest(expandedLight) {
                setContent { Themed(expandedLight) { ResourceListScreen(shown, onIntent = {}) } }
                val spoken = words(rowTag(shown.rows.single().key))
                assertTrue(said in spoken, "\"$said\" in \"$spoken\"")
                if (silent != null) assertTrue(silent !in spoken, "\"$silent\" in \"$spoken\"")
            }
        }
    }

    /** A phone says a row as one text. What does not fit is left out by whole values, never inside the mark of a hidden character. */
    @Test
    fun aRowTooLongToSayEndsAfterAWholeValue() = uiTest(compactLight) {
        val names = listOf("Name") + List(9) { "C$it" } + "Age"
        val hostile = "x".repeat(100) + "\u202E".repeat(156)
        val cells = listOf("web") + List(9) { hostile + "\u202E".repeat(344) } + "63m"
        val row = Fixtures.podRow("web").copy(cells = cells.map { CellValue.Text(it) })
        val shown = ListFixtures.ready(Fixtures.podTable(row).copy(columns = names.map { TableColumn(it, "string") }))
        setContent { Themed(compactLight) { ResourceListScreen(shown, onIntent = {}) } }
        val said = onNodeWithTag(rowTag(shown.rows.single().key)).fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        val whole = (1..2).joinToString("") { "C$it ${"x".repeat(100)}${"‹U+202E›".repeat(156)} 344 more characters, " }
        assertTrue(said.any { it == whole + "7 more values" }, "$said")
    }

    /** The server's own word for the state is not said once more by the glyph. */
    @Test
    fun aReasonThatIsTheStatesWordIsSaidOnce() = uiTest(compactLight) {
        setContent { Themed(compactLight) { ResourceListScreen(certificates, onIntent = {}) } }
        val config = onNodeWithTag(rowTag(certificates.rows.single().key)).fetchSemanticsNode().config
        assertNull(config.getOrNull(SemanticsProperties.StateDescription))
    }

    /** On a tablet the word of the state was a stop of its own in each row. */
    @Test
    fun aRowOfTheTableIsOneStopAndItsDetailsButton() = uiTest(expandedLight) {
        setContent { Themed(expandedLight) { ResourceListScreen(state, onIntent = {}) } }
        val row = hasAnyAncestor(hasTestTag(rowTag(state.rows.single().key)))
        assertEquals(0, onAllNodes(row and hasText("CrashLoopBackOff", substring = true)).fetchSemanticsNodes().size)
        assertTrue("Failed" in words(rowTag(state.rows.single().key)), words(rowTag(state.rows.single().key)))
    }

    /** The screen's title says the kind and where: the shell adds no heading of its own before it. */
    @Test
    fun theListHasOneTitle() = assertShowsItsOwnTitle("pods in shop") { ResourceListScreen(state, onIntent = {}) }

    /** The row a screen reader is on keeps what it said: the text beside it goes on. */
    @Test
    fun theRowBeingReadKeepsItsAge() = uiTest(compactLight) {
        val reader = TestReader()
        var now by mutableStateOf(Instant.fromEpochSeconds(1_800_000_000))
        val time = TestTimeSource()
        val row = crashing.copy(since = mapOf(4 to time.markNow() - 63.minutes))
        val running = ListFixtures.ready(Fixtures.podTable(row))
        val tag = rowTag(running.rows.single().key)
        setContent {
            Themed(compactLight) { reader.Provide { ResourceListScreen(running, onIntent = {}, clock = { now }) } }
        }
        assertTrue("age 63 minutes" in words(tag), words(tag))
        reader.goTo(tag)
        waitForIdle()
        time += 5.minutes
        now += 5.minutes
        waitForIdle()
        assertTrue("age 63 minutes" in words(tag), words(tag))
        onAllNodes(hasText("68m", substring = true), useUnmergedTree = true).onFirst().assertExists("the drawn age goes on")
        reader.goTo(null)
        waitForIdle()
        assertTrue("age 68 minutes" in words(tag), words(tag))
    }

    /** The focus is in the field while the rows change below it. */
    @Test
    fun theCountAFilterLeavesIsSaidOnce() = uiTest(compactLight) {
        var shown by mutableStateOf(ListFixtures.ready())
        setContent { Themed(compactLight) { ResourceListScreen(shown, onIntent = {}) } }
        readerSettles()
        assertEquals(emptyList(), announcements(), "a list that opens")
        shown = ListFixtures.ready(prefs = ListPrefs(text = ListFilter.Text("api")))
        mainClock.advanceTimeBy(300)
        assertEquals(emptyList(), announcements(), "while the user types")
        readerSettles()
        assertEquals(listOf("2 of 8 shown"), announcements())
        repeat(5) { readerSettles() }
        shown = shown.copy(now = shown.now + 5.minutes, rows = shown.rows.take(1))
        readerSettles()
        assertEquals(emptyList(), announcements(), "a row that goes by itself")
    }

    @Test
    fun aListThatMayNotBeReadIsSaidOnce() {
        val live = ListFixtures.ready()
        for ((next, said) in listOf(
            ListFixtures.forbidden() to "No permission to list",
            live.copy(phase = ListPhase.Failed(KubeFailure.Timeout), rows = emptyList(), totalRows = 0) to "Could not list",
        )) {
            uiTest(compactLight) {
                var shown by mutableStateOf(live.copy(phase = ListPhase.Syncing, rows = emptyList(), totalRows = 0))
                setContent { Themed(compactLight) { ResourceListScreen(shown, onIntent = {}) } }
                readerSettles()
                shown = next
                readerSettles()
                assertEquals(1, announcements().size, "$said: ${announcements()}")
                assertTrue(announcements().single().startsWith(said), "${announcements()}")
                repeat(5) { readerSettles() }
                shown = shown.copy(now = shown.now + 5.minutes)
                readerSettles()
                assertEquals(emptyList(), announcements(), "once")
            }
        }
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
        val live = ListFixtures.ready().copy(cluster = "LAB")
        val lost = ListFixtures.unreachable().copy(cluster = "LAB")
        assertSaysLossAndReturn("LAB") { ResourceListScreen(if (it) lost else live, onIntent = {}) }
    }
}
