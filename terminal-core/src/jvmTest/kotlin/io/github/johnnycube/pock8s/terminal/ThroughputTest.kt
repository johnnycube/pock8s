package io.github.johnnycube.pock8s.terminal

import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `cat` of a large file must not allocate per character (backlog M0-6). The JVM counts the bytes a thread allocates,
 * which common code cannot, so this test lives in jvmTest.
 */
class ThroughputTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    /** A log line with colour, as `kubectl logs` of a coloured logger or `ls --color` writes it. */
    private fun chunk(): ByteArray {
        val text = StringBuilder()
        for (index in 0 until 400) {
            text.append("\u001b[32m2026-12-08T10:00:00Z\u001b[0m \u001b[38;5;208mINFO\u001b[m request $index served in 12ms ")
            text.append("path=/api/v1/namespaces/default/pods status=200 \u001b[1;38;2;255;128;0mfast\u001b[0m\r\n")
        }
        return text.toString().encodeToByteArray()
    }

    @Test
    fun `cat of a large file into a full scrollback allocates almost nothing`() {
        val terminal = Terminal(120, 40)
        val bytes = chunk()
        // Fill the 5,000 line scrollback first: until it is full, every line that scrolls off is a new line.
        while (terminal.scrollbackSize < TerminalLimits.DEFAULT_SCROLLBACK) terminal.write(bytes)
        repeat(20) { terminal.write(bytes) }

        val thread = Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(thread)
        val started = System.nanoTime()
        var written = 0L
        while (written < 20_000_000) {
            terminal.write(bytes)
            written += bytes.size
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val allocated = threads.getThreadAllocatedBytes(thread) - before

        println("terminal-core: $written bytes in $elapsedMs ms, $allocated bytes allocated")
        // One allocation per character would be at least 16 bytes each, 320 MB here. The bound leaves room for the
        // JIT and the test's own bookkeeping, nothing more.
        assertTrue(allocated < 2_000_000, "allocated $allocated bytes for $written bytes of output")
        terminal.checkInvariants()
    }

    private fun filled(columns: Int, rows: Int): Terminal {
        val terminal = Terminal(columns, rows)
        val line = (0 until columns).map { 'a' + it % 26 }.joinToString("")
        val chunk = "$line\r\n".repeat(100).encodeToByteArray()
        while (terminal.scrollbackSize < TerminalLimits.DEFAULT_SCROLLBACK) terminal.write(chunk)
        return terminal
    }

    @Test
    fun `a height change as the keyboard shows and hides allocates only the row arrays`() {
        val terminal = filled(200, 60)
        terminal.resize(200, 59)
        terminal.resize(200, 60)
        val thread = Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(thread)
        val started = System.nanoTime()
        repeat(50) { terminal.resize(200, if (it % 2 == 0) 40 else 60) }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val allocated = threads.getThreadAllocatedBytes(thread) - before
        println("terminal-core: 50 height changes at 200x60 with 5,000 lines in $elapsedMs ms, $allocated bytes allocated")
        // The reflow allocated about 12 MB per resize here; the row arrays are a few hundred bytes each.
        assertTrue(allocated < 1_000_000, "allocated $allocated bytes for 50 height changes")
        terminal.checkInvariants()
    }

    @Test
    fun `a width change reflows the scrollback once and is reported`() {
        val terminal = filled(200, 60)
        val thread = Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(thread)
        val started = System.nanoTime()
        terminal.resize(120, 60)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val allocated = threads.getThreadAllocatedBytes(thread) - before
        println("terminal-core: width 200 to 120 with 5,000 lines in $elapsedMs ms, $allocated bytes allocated")
        // New lines of the new width for screen and scrollback: about 12 bytes a cell plus the line objects.
        assertTrue(allocated < 5_000 * 2 * 120 * 12 + 10_000_000, "allocated $allocated bytes")
        terminal.checkInvariants()
    }

    @Test
    fun `REP cannot turn a few bytes into much work`() {
        val input = ("a" + "\u001b[65535b".repeat(20_000)).encodeToByteArray()
        val terminal = Terminal(TerminalLimits.MAX_COLUMNS, TerminalLimits.MAX_ROWS)
        terminal.write(input.copyOf(1_000))
        val started = System.nanoTime()
        terminal.write(input)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("terminal-core: ${input.size} bytes of REP 65535 at the largest size in $elapsedMs ms")
        // At most one line, 1,000 cells, per 8 input bytes. Before the bound this took seconds; the budget is loose for
        // a shared machine.
        assertTrue(elapsedMs < 3_000, "REP took $elapsedMs ms")
    }

    @Test
    fun `a scrollback full of combining marks reflows and renders in time`() {
        // Every cell carries a mark: 3 bytes of output a cell. Kept unsorted, the marks cost O(columns) a cell, and this
        // reflow took 4.2 s and reading the screen's marks about 1 s.
        val columns = TerminalLimits.MAX_COLUMNS
        val terminal = Terminal(columns, TerminalLimits.MAX_ROWS)
        val chunk = "a\u0301".repeat(columns).repeat(100).encodeToByteArray()
        val lines = TerminalLimits.MAX_SCROLLBACK_CELLS / columns
        while (terminal.scrollbackSize < lines) terminal.write(chunk)

        var started = System.nanoTime()
        terminal.resize(columns - 1, TerminalLimits.MAX_ROWS)
        val reflowMs = (System.nanoTime() - started) / 1_000_000

        started = System.nanoTime()
        var marked = 0
        var wrong = 0
        repeat(4) {
            for (row in 0 until terminal.rows) {
                val line = terminal.line(row)
                for (column in 0 until line.columns) {
                    val marks = line.combiningMarks(column)
                    if (line.codePoint(column) == 'a'.code && marks?.singleOrNull() == 0x301) {
                        marked++
                    } else if (line.codePoint(column) != 0 || marks != null) {
                        wrong++
                    }
                }
            }
        }
        val renderMs = (System.nanoTime() - started) / 1_000_000
        println(
            "terminal-core: fully marked ${columns}x${TerminalLimits.MAX_ROWS}, $lines lines: reflow $reflowMs ms, 4 reads of the screen's marks $renderMs ms",
        )
        assertEquals(0, wrong, "every character keeps its one mark")
        // The output is one long line, so every row but the last is full.
        assertTrue(marked >= 4 * (terminal.rows - 1) * (columns - 1), "$marked marked cells")
        // Loose budgets for a shared machine; sorted marks take tens of milliseconds here.
        assertTrue(reflowMs < 2_000, "reflow took $reflowMs ms")
        assertTrue(renderMs < 2_000, "reading the marks took $renderMs ms")
        terminal.checkInvariants()
    }
}
