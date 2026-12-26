package io.github.johnnycube.pock8s.feature.terminal

import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The picture the renderer gets of the terminal. */
class TerminalEngineTest {
    /** Scrolled back, the lines being read stay where they are while the program prints on. */
    @Test
    fun newOutputWhileScrolledBackKeepsTheLinesInView() = runTest {
        val engine = TerminalEngine(20, 5, UnconfinedTestDispatcher(testScheduler))
        engine.feed((1..30).joinToString("\r\n").encodeToByteArray())
        engine.scrollBy(10)
        val read = engine.frame.value.text
        engine.feed("\r\n31\r\n32\r\n33".encodeToByteArray())
        assertEquals(read, engine.frame.value.text)
        assertEquals(13, engine.frame.value.scrolledBack)
        engine.scrollToBottom()
        assertEquals("29\n30\n31\n32\n33", engine.frame.value.text)
    }

    @Test
    fun aFrameCountsTheLinesThatLeftTheScreen() = runTest {
        val engine = TerminalEngine(20, 5, UnconfinedTestDispatcher(testScheduler))
        assertEquals(0, engine.frame.value.scrolledOff)
        engine.feed((1..30).joinToString("\r\n").encodeToByteArray())
        assertEquals(25, engine.frame.value.scrolledOff)
    }

    /** Each cell with a combining mark is in the line's map, at its column, on a line full of them too. */
    @Test
    fun everyMarkedCellOfALineIsKept() = runTest {
        val engine = TerminalEngine(20, 5, UnconfinedTestDispatcher(testScheduler))
        engine.feed(("ab" + "e\u0301".repeat(18)).encodeToByteArray())
        assertEquals((2 until 20).associateWith { "e\u0301" }, engine.frame.value.lines.first().marked)
        assertEquals(emptyMap(), engine.frame.value.lines.last().marked)
    }
}
