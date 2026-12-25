package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.withKeyDown
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace
import io.github.johnnycube.pock8s.ui.overlay.FocusAfterOverlay
import io.github.johnnycube.pock8s.ui.overlay.LocalFocusAfterOverlay
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The followed log under a keyboard and a screen reader: what pauses it, and what keeps the line being read. */
@OptIn(ExperimentalTestApi::class)
class LogKeysTest {
    private var state by mutableStateOf(LogsFixtures.lines(rows = LogsFixtures.rows(60)))
    private val intents = mutableListOf<LogsIntent>()
    private val list = LazyListState()
    private val reader = ReaderPlace()
    private val overlay = FocusAfterOverlay {}

    /** As the ViewModel answers: a line opens and closes, follow pauses and goes on. */
    private fun onIntent(intent: LogsIntent) {
        intents += intent
        when (intent) {
            is LogsIntent.OpenLine -> state = state.copy(selected = intent.row)
            LogsIntent.CloseLine -> state = state.copy(selected = null)
            LogsIntent.Pause -> state = state.copy(following = false)
            LogsIntent.Follow -> state = state.copy(following = true)
            else -> Unit
        }
    }

    private fun render(variant: ScreenshotVariant = compactLight, block: DesktopComposeUiTest.() -> Unit) = uiTest(variant) {
        setContent {
            Themed(variant) {
                CompositionLocalProvider(LocalReaderPlace provides reader, LocalFocusAfterOverlay provides overlay) {
                    LogsScreen(state, ::onIntent, listState = list)
                }
            }
        }
        waitForIdle()
        block()
    }

    private fun DesktopComposeUiTest.press(key: Key, shift: Boolean = false) {
        onRoot().performKeyInput { if (shift) withKeyDown(Key.ShiftLeft) { pressKey(key) } else pressKey(key) }
        waitForIdle()
    }

    private fun DesktopComposeUiTest.focusedTag(): String? =
        onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.getOrNull(SemanticsProperties.TestTag)

    private fun DesktopComposeUiTest.focusedKey(): Long = checkNotNull(focusedTag()?.removePrefix("log:")?.toLongOrNull()) { "no line" }

    /** Tab until the focus is on a line; the tags on the way. */
    private fun DesktopComposeUiTest.tabToTheLog(shift: Boolean = false): String {
        repeat(20) {
            press(Key.Tab, shift)
            focusedTag()?.takeIf { it.startsWith("log:") }?.let { return it }
        }
        error("Tab does not reach the log")
    }

    private fun DesktopComposeUiTest.readerAt(tag: String?) {
        runOnIdle { reader.at(tag) }
        waitForIdle()
    }

    /** Lets go of the [count] oldest rows, as a full buffer does when new lines come. */
    private fun DesktopComposeUiTest.dropOldest(count: Int) {
        runOnIdle { state = state.copy(rows = state.rows.drop(count)) }
        waitForIdle()
    }

    /** A paused log of 400 lines, its first line at the top. */
    private fun DesktopComposeUiTest.longLog() {
        val line = state.rows.filterIsInstance<LogRow.Line>().first()
        runOnIdle { state = state.copy(rows = (1L..400L).map { line.copy(key = it) }, following = false) }
        scrollTo(1)
    }

    private fun DesktopComposeUiTest.scrollTo(key: Long) {
        runOnIdle { list.requestScrollToItem(key.toInt() - 1) }
        waitForIdle()
        assertEquals(key, topLine())
    }

    private fun topLine() = list.layoutInfo.visibleItemsInfo.first().key

    @Test
    fun followFromTheChipEndsAPauseMadeByScrolling() = render {
        onNodeWithTag(LOG_LIST_TAG).performTouchInput { swipeDown() }
        waitForIdle()
        assertEquals(false, state.following)
        onNodeWithTag(FOLLOW_PILL_TAG).assertExists()
        onNodeWithTag(FOLLOW_CHIP_TAG).performClick()
        waitForIdle()
        onNodeWithTag(FOLLOW_PILL_TAG).assertDoesNotExist()
        onNodeWithTag(logRowTag(state.rows.last().key)).assertIsDisplayed()
        assertTrue(!list.canScrollForward)
    }

    /** One stop between the toolbar and the pill, whatever the length of the log; both ways. */
    @Test
    fun tabEntersTheLogOnceAndLeavesIt() = listOf(compactLight, expandedLight).forEach { variant ->
        state = LogsFixtures.lines(rows = LogsFixtures.rows(60))
        render(variant) {
            tabToTheLog()
            press(Key.Tab)
            assertEquals(true, focusedTag()?.startsWith("log:") != true, "${focusedTag()}")
            onNodeWithTag(FOLLOW_PILL_TAG).assertExists()
            press(Key.Tab, shift = true)
            assertEquals(true, focusedTag()?.startsWith("log:"), "back into the log")
            press(Key.Tab, shift = true)
            assertEquals(true, focusedTag()?.startsWith("log:") != true, "and out of it at the front")
        }
    }

    @Test
    fun aLineWithTheKeyboardsFocusPausesTheLog() = render {
        tabToTheLog()
        assertEquals<List<LogsIntent>>(listOf(LogsIntent.Pause), intents)
    }

    @Test
    fun arrowsGoFromLineToLineAndStopAtTheEnds() = render {
        val lines = state.rows.filterIsInstance<LogRow.Line>().map { logRowTag(it.key) }
        val first = tabToTheLog()
        press(Key.DirectionUp)
        assertEquals(lines[lines.indexOf(first) - 1], focusedTag())
        press(Key.DirectionDown)
        assertEquals(first, focusedTag())
        repeat(lines.size + 3) { press(Key.DirectionUp) }
        assertEquals(lines.first(), focusedTag())
        onNodeWithTag(lines.first()).assertIsDisplayed()
        repeat(lines.size + 3) { press(Key.DirectionDown) }
        assertEquals(lines.last(), focusedTag())
        onNodeWithTag(lines.last()).assertIsDisplayed()
    }

    @Test
    fun pageAndHomeAndEndMoveInTheLog() = render {
        longLog()
        assertEquals(logRowTag(1), tabToTheLog())
        val lastInView = list.layoutInfo.visibleItemsInfo.last { it.offset + it.size <= list.layoutInfo.viewportEndOffset }.key
        press(Key.PageDown)
        val page = focusedKey()
        assertTrue(page in 10L..(lastInView as Long), "$page, no line is passed over after $lastInView")
        onNodeWithTag(logRowTag(page)).assertIsDisplayed()
        press(Key.PageDown)
        assertTrue(focusedKey() > page)
        press(Key.PageUp)
        press(Key.PageUp)
        assertEquals(1L, focusedKey())
        press(Key.MoveEnd)
        assertEquals(400L, focusedKey())
        onNodeWithTag(logRowTag(400)).assertIsDisplayed()
        press(Key.PageDown)
        assertEquals(400L, focusedKey())
        press(Key.MoveHome)
        assertEquals(1L, focusedKey())
        onNodeWithTag(logRowTag(1)).assertIsDisplayed()
        press(Key.DirectionDown)
        assertEquals(2L, focusedKey())
        assertEquals(false, state.following, "the end is a line like the others, not Follow")
    }

    /** A page that ends the log goes to its last line, as there is no page after it to go to. */
    @Test
    fun aPageThatEndsTheLogGoesToItsLastLine() = render {
        longLog()
        tabToTheLog()
        repeat(40) { press(Key.PageDown) }
        assertEquals(400L, focusedKey())
        repeat(40) { press(Key.PageUp) }
        assertEquals(1L, focusedKey())
    }

    /** The pill goes when it is pressed; the next Tab goes on behind the log and not from the top of the screen. */
    @Test
    fun thePillPressedByAKeyLeavesTheFocusBehindTheLog() = render {
        tabToTheLog()
        press(Key.Tab)
        press(Key.Enter)
        assertEquals(LogsIntent.Follow, intents.last())
        onNodeWithTag(FOLLOW_PILL_TAG).assertDoesNotExist()
        press(Key.Tab, shift = true)
        assertEquals(true, focusedTag()?.startsWith("log:"), "${focusedTag()}")
    }

    @Test
    fun aLineBeingReadHoldsTheLog() = render {
        readerAt(logRowTag(state.rows.last().key))
        assertEquals<List<LogsIntent>>(listOf(LogsIntent.Pause), intents)
        readerAt(FOLLOW_CHIP_TAG)
        assertEquals(1, intents.size)
    }

    /** A full buffer drops the line a screen reader is on: it stays, above the others, until the reader goes on. */
    @Test
    fun theLineBeingReadStaysWhenTheBufferLetsGoOfIt() = render {
        val read = logRowTag(state.rows.filterIsInstance<LogRow.Line>()[3].key)
        runOnIdle {
            state = state.copy(following = false)
            list.requestScrollToItem(0)
        }
        readerAt(read)
        repeat(3) {
            dropOldest(5)
            onNodeWithTag(read).assertIsDisplayed()
            onNodeWithTag(logRowTag(state.rows.first().key)).assertIsDisplayed()
        }
        readerAt(logRowTag(state.rows.first().key))
        onNodeWithTag(read).assertDoesNotExist()
    }

    /** The same for a keyboard: the focus stays on the line, opens it, gets it back from the sheet, and goes on from it. */
    @Test
    fun theFocusStaysOnALineTheBufferLetGoOf() = render {
        val line = tabToTheLog()
        repeat(3) {
            dropOldest(state.rows.indexOfFirst { logRowTag(it.key) == line } + 2)
            assertEquals(line, focusedTag())
            onNodeWithTag(line).assertIsDisplayed()
        }
        press(Key.Enter)
        assertEquals(line, state.selected?.let { logRowTag(it.key) })
        press(Key.Escape)
        assertEquals(null, state.selected)
        assertEquals(line, focusedTag())
        press(Key.DirectionDown)
        assertEquals(logRowTag(state.rows.first().key), focusedTag())
        onNodeWithTag(line).assertDoesNotExist()
    }

    /** The keys that move in the log do nothing to it from the sheet of a line. */
    @Test
    fun theKeysOfTheLogLeaveItAloneWhileALinesSheetIsOpen() = render {
        longLog()
        tabToTheLog()
        press(Key.Enter)
        val selected = checkNotNull(state.selected) { "Enter opens the line" }
        listOf(Key.PageDown, Key.MoveEnd, Key.PageUp, Key.MoveHome, Key.DirectionDown).forEach { key ->
            press(key)
            assertEquals(1L, topLine(), "$key")
            assertEquals(selected, state.selected, "$key")
        }
        press(Key.Escape)
        assertEquals(logRowTag(selected.key), focusedTag())
    }

    /** While its sheet is open nothing of the log is in reach: the line stays all the same, until the reader goes on from it. */
    @Test
    fun aLineOpenedByTheReaderStaysUntilTheReaderGoesOn() = render {
        val row = state.rows.filterIsInstance<LogRow.Line>()[3]
        val read = logRowTag(row.key)
        runOnIdle {
            state = state.copy(following = false)
            list.requestScrollToItem(0)
        }
        readerAt(read)
        runOnIdle { onIntent(LogsIntent.OpenLine(row)) }
        waitForIdle()
        onNodeWithTag(read).assertDoesNotExist()
        readerAt(null)
        dropOldest(10)
        runOnIdle { onIntent(LogsIntent.CloseLine) }
        waitForIdle()
        onNodeWithTag(read).assertIsDisplayed()
        readerAt(read)
        dropOldest(5)
        onNodeWithTag(read).assertIsDisplayed()
        readerAt(logRowTag(state.rows.first().key))
        onNodeWithTag(read).assertDoesNotExist()
    }

    @Test
    fun aLineTheReaderLeftMovesNothing() = render {
        longLog()
        readerAt(logRowTag(4))
        readerAt(FOLLOW_CHIP_TAG)
        scrollTo(200)
        dropOldest(10)
        assertEquals(200L, topLine())
        runOnIdle { list.requestScrollToItem(0) }
        waitForIdle()
        onNodeWithTag(logRowTag(4)).assertDoesNotExist()
    }

    /** Follow lets go of the line: a pause much later does not bring it back. */
    @Test
    fun followLetsGoOfTheLineThatWasRead() = render {
        longLog()
        readerAt(logRowTag(4))
        runOnIdle { state = state.copy(following = true) }
        waitForIdle()
        dropOldest(50)
        runOnIdle { state = state.copy(following = false) }
        waitForIdle()
        assertTrue(list.firstVisibleItemIndex > 100, "${topLine()}")
        runOnIdle { list.requestScrollToItem(0) }
        waitForIdle()
        onNodeWithTag(logRowTag(4)).assertDoesNotExist()
    }

    /** Scrolled on from the line with the focus or the reader: the buffer lets go of it, and the log stays where it is. */
    @Test
    fun aLineOutOfSightMovesNothing() = render {
        longLog()
        tabToTheLog()
        scrollTo(200)
        repeat(3) {
            dropOldest(10)
            assertEquals(200L, topLine())
            assertEquals(logRowTag(1), focusedTag())
        }
    }

    @Test
    fun aPauseByTheReaderCountsAndThePillFollowsAgain() = render {
        readerAt(logRowTag(state.rows.last().key))
        runOnIdle { state = state.copy(newLines = 3) }
        onNodeWithText("3 new lines").assertIsDisplayed().performClick()
        assertEquals(LogsIntent.Follow, intents.last())
    }
}
