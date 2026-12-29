package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.SidewaysKeyboard
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import io.github.johnnycube.pock8s.ui.testing.endOf
import io.github.johnnycube.pock8s.ui.testing.forEveryCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The newest lines of a log can be reached, whatever the system draws over the window's bottom, and a log that follows shows them. */
@OptIn(ExperimentalTestApi::class)
class LogEndTest {
    private val rows = LogsFixtures.rows(count = 200)

    /** Where the newest line ends. */
    private fun DesktopComposeUiTest.newest(of: List<LogRow> = rows): Dp =
        onNodeWithTag(logRowTag(of.last().key)).assertIsDisplayed().getUnclippedBoundsInRoot().bottom

    @Test
    fun theNewestLineScrollsClearOfAFloatingTaskbar() {
        val paused = LogsFixtures.lines(rows, following = false)
        assertRoomForTheTaskbar(hasTestTag(LOG_LIST_TAG), margin = 8.dp) { LogsScreen(paused, onIntent = {}) }
    }

    /** Each new batch brings its last line to the same place, above the room for the taskbar. */
    @Test
    fun aLogThatFollowsRestsAboveTheRoomForTheTaskbar() {
        var state by mutableStateOf(LogsFixtures.lines(rows.dropLast(20)))
        ScreenshotMatrix.renderWindow(1280, 800, content = { LogsScreen(state, onIntent = {}) }) {
            assertEquals(752.dp, newest(state.rows))
            state = LogsFixtures.lines(rows)
            waitForIdle()
            assertEquals(752.dp, newest())
        }
    }

    /** The keyboard opens for the filter: the newest lines lay under it until the next one came. */
    @Test
    fun aLogThatFollowsStaysAtItsEndWhileTheKeyboardOpensAndCloses() =
        forEveryCase(Triple(1280, 800, 48.dp), Triple(400, 860, 8.dp)) { (width, height, room) ->
            var keyboard by mutableStateOf(0.dp)
            val state = LogsFixtures.lines(rows)
            ScreenshotMatrix.renderWindow(width, height, content = {
                LogsScreen(state, onIntent = {}, keyboard = WindowInsets(bottom = keyboard))
            }) {
                assertEquals(height.dp - room, newest())
                keyboard = 400.dp
                waitForIdle()
                assertEquals((height - 400 - 8).dp, newest(), "above the keyboard")
                onNodeWithTag(LOG_FILTER_TAG).assertIsDisplayed()
                keyboard = 0.dp
                waitForIdle()
                assertEquals(height.dp - room, newest(), "the keyboard is gone")
            }
        }

    /**
     * As in the app, where the log ends above the activity panel, or above a bar of writes that stands on the keyboard. A keyboard
     * that slides away uncovers the log before it is gone, so the log has its height again before it has its room.
     */
    @Test
    fun aLogThatFollowsHasItsRoomAgainWhenTheKeyboardHasSlidAway() = forEveryCase(false, true, name = { "writes: $it" }) { writes ->
        var keyboard by mutableStateOf(0.dp)
        val state = LogsFixtures.lines(rows)
        ScreenshotMatrix.renderWindow(1280, 800, content = {
            val insets = WindowInsets(bottom = keyboard)
            Column {
                Box(Modifier.weight(1f).then(if (writes) Modifier.consumeWindowInsets(insets) else Modifier)) {
                    LogsScreen(state, onIntent = {}, keyboard = insets)
                }
                Spacer(Modifier.height(if (writes) maxOf(keyboard, 80.dp) else 80.dp))
            }
        }) {
            assertEquals(672.dp, newest())
            listOf(400 to 392, 40 to 712, 0 to 672).forEach { (height, end) ->
                keyboard = height.dp
                waitForIdle()
                assertEquals(end.dp, newest(), "with a keyboard of $height dp, writes: $writes")
            }
        }
    }

    private fun manySources() = LogsFixtures.sources().let { few ->
        val more = (1..20).map { number ->
            few.first().run { copy(source = source.copy(pod = "orders-$number"), label = "orders-$number") }
        }
        LogsFixtures.lines(rows, sources = few + more)
    }

    /** The left end of the floating taskbar reaches over the sources beside the log. */
    @Test
    fun theLastSourceBesideTheLogScrollsClearOfAFloatingTaskbar() {
        val state = manySources()
        fun room(keyboard: Int): Dp {
            var room = 0.dp
            ScreenshotMatrix.renderWindow(1280, 800, content = {
                LogsScreen(state, onIntent = {}, keyboard = WindowInsets(bottom = keyboard.dp))
            }) { room = endOf(hasTestTag(SOURCE_LIST_TAG)).let { it.list - it.row } }
            return room
        }
        assertEquals(48.dp, room(keyboard = 0))
        assertEquals(0.dp, room(keyboard = 400), "no room for a taskbar that the keyboard covers")
    }

    /** The title, the target and the sources gave the filter no room, and the toggles and every line lay under the keyboard. */
    @Test
    fun aPhoneHeldSidewaysShowsTheFilterTheTogglesAndTheNewestLineAboveTheKeyboard() {
        // Of a line that wraps, only the end is certain to be seen.
        fun LogsScreenState.endsInAShortLine() = copy(rows = rows.dropLastWhile { it !is LogRow.Line || it.line.text.length > 40 })
        for (state in listOf(LogsFixtures.lines(rows), LogsFixtures.single()).map { it.endsInAShortLine() }) {
            forEveryCase(1f, 1.3f, 1.5f, 2f, name = { "sources: ${state.sources.size}, font scale $it" }) { scale ->
                val phone = SidewaysKeyboard()
                phone.render(scale, { LogsScreen(state, onIntent = {}, keyboard = it) }) {
                    with(phone) {
                        onNodeWithText("Logs").assertIsDisplayed()
                        val filter = onNodeWithTag(LOG_FILTER_TAG)
                        typesIn(filter)
                        filter.assertIsFocused()
                        val field = assertInSight("the filter", filter)
                        assertTrue(field.right - field.left >= 140.dp, "room for what is typed: $field")
                        assertInSight("Follow", onNodeWithTag(FOLLOW_CHIP_TAG))
                        for (toggle in listOf("Wrap", "Time", "Previous", "Copy")) {
                            val bounds = onNodeWithText(toggle).getUnclippedBoundsInRoot()
                            assertTrue(bounds.top >= 52.dp && bounds.bottom <= 157.dp, "$toggle: $bounds")
                        }
                        val line = assertInSight("the newest line", onNodeWithTag(logRowTag(state.rows.last().key)))
                        assertTrue(line.top >= field.bottom, "$line below $field")
                        closes()
                        filter.assertIsFocused()
                        onNodeWithText("Logs").assertIsDisplayed()
                    }
                }
            }
        }
    }

    /** The keyboard of the palette or of a picker takes nothing away. */
    @Test
    fun aKeyboardForAnotherFieldLeavesTheTitleAndTheSourcesOnAPhoneHeldSideways() {
        val state = LogsFixtures.lines(rows)
        val phone = SidewaysKeyboard()
        phone.render(content = { LogsScreen(state, onIntent = {}, keyboard = it) }) {
            with(phone) {
                onNodeWithTag(FOLLOW_CHIP_TAG).requestFocus()
                opens()
                onNodeWithTag(LOG_FILTER_TAG).assertIsNotFocused().assertIsDisplayed()
                onNodeWithText("Logs").assertIsDisplayed()
                onNodeWithTag(SOURCES_BUTTON_TAG).assertIsDisplayed()
            }
        }
    }

    /** Who reads older lines keeps them when the keyboard opens. */
    @Test
    fun aPausedLogStaysWhereItIsWhenTheKeyboardOpens() {
        var keyboard by mutableStateOf(0.dp)
        val paused = LogsFixtures.lines(rows, following = false)
        ScreenshotMatrix.renderWindow(400, 860, content = {
            LogsScreen(paused, onIntent = {}, keyboard = WindowInsets(bottom = keyboard))
        }) {
            val first = onNodeWithTag(logRowTag(rows.first().key))
            val before = first.assertIsDisplayed().getUnclippedBoundsInRoot()
            keyboard = 400.dp
            waitForIdle()
            assertEquals(before, first.assertIsDisplayed().getUnclippedBoundsInRoot())
        }
    }
}
