package io.github.johnnycube.pock8s.terminal

/**
 * The rows of one screen, main or alternate, and the main screen's scrollback as a ring. Lines move by reference: a
 * line scrolled off the top goes into the ring, and the line the full ring drops is cleared and comes back as the new
 * bottom line, so `cat` of a large file allocates nothing once the scrollback is full.
 *
 * The ring holds at most [requestedHistory] lines, and never more cells than [TerminalLimits.MAX_SCROLLBACK_CELLS]:
 * a wide screen keeps fewer lines.
 */
internal class ScreenBuffer(columns: Int, rows: Int, private val requestedHistory: Int) {
    var columns: Int = columns
        private set
    var rows: Int = rows
        private set
    var lines: Array<TerminalLine> = Array(rows) { TerminalLine(columns) }
        private set
    private var scratch: Array<TerminalLine?> = arrayOfNulls(rows)

    private val history: Array<TerminalLine?> = arrayOfNulls(requestedHistory)
    private var historyStart = 0
    private var historyLimit = historyLimitFor(columns)
    var historySize: Int = 0
        private set

    /** Lines that ever left the top for the scrollback, also those it did not keep. Never goes back. */
    var pushedLines: Long = 0
        private set

    /** The cursor DECSC saved on this screen, or null. */
    var saved: SavedCursor? = null

    /**
     * Lines a shorter screen gave up, kept for the next taller one, so the keyboard showing and hiding allocates no
     * lines. At most [TerminalLimits.MAX_ROWS] of the current width.
     */
    private val spare = ArrayList<TerminalLine>()

    private fun freshLine(): TerminalLine = spare.removeLastOrNull()?.also { it.reset(columns, 0L) } ?: TerminalLine(columns)

    private fun keepSpare(line: TerminalLine) {
        if (spare.size < TerminalLimits.MAX_ROWS) spare += line
    }

    /** A line of the scrollback, 0 the oldest. */
    fun historyLine(index: Int): TerminalLine = history[(historyStart + index) % history.size]!!

    fun clearHistory() {
        history.fill(null)
        historyStart = 0
        historySize = 0
    }

    private fun historyLimitFor(columns: Int): Int = minOf(requestedHistory, TerminalLimits.MAX_SCROLLBACK_CELLS / columns)

    /** Adds a line to the scrollback and returns the line that is free now: the dropped oldest one, or null. */
    private fun pushHistory(line: TerminalLine): TerminalLine? {
        pushedLines++
        if (historyLimit == 0) return line
        var dropped: TerminalLine? = null
        if (historySize >= historyLimit) {
            dropped = history[historyStart]
            history[historyStart] = null
            historyStart = (historyStart + 1) % history.size
            historySize--
        }
        history[(historyStart + historySize) % history.size] = line
        historySize++
        return dropped
    }

    /** Takes the newest line out of the scrollback. */
    private fun popHistory(): TerminalLine {
        val index = (historyStart + historySize - 1) % history.size
        val line = history[index]!!
        history[index] = null
        historySize--
        return line
    }

    /** Scrolls rows [top] to [bottom] up by [count]; the lines leaving the top go to the scrollback when [save]. */
    fun scrollUp(top: Int, bottom: Int, count: Int, style: Long, save: Boolean) {
        val n = count.coerceAtMost(bottom - top + 1)
        if (n <= 0) return
        for (i in 0 until n) scratch[i] = lines[top + i]
        lines.copyInto(lines, top, top + n, bottom + 1)
        for (i in 0 until n) {
            val leaving = scratch[i]!!
            scratch[i] = null
            val free = if (save) pushHistory(leaving) else leaving
            val fresh = free ?: TerminalLine(columns)
            fresh.reset(columns, style)
            lines[bottom - n + 1 + i] = fresh
        }
    }

    /** Scrolls rows [top] to [bottom] down by [count]; blank lines come in at the top. */
    fun scrollDown(top: Int, bottom: Int, count: Int, style: Long) {
        val n = count.coerceAtMost(bottom - top + 1)
        if (n <= 0) return
        for (i in 0 until n) scratch[i] = lines[bottom - n + 1 + i]
        lines.copyInto(lines, top + n, top, bottom + 1 - n)
        for (i in 0 until n) {
            val fresh = scratch[i]!!
            scratch[i] = null
            fresh.reset(columns, style)
            lines[top + i] = fresh
        }
    }

    fun clear(style: Long) {
        for (line in lines) line.reset(columns, style)
    }

    /**
     * Resizes without reflow: rows are cut or added at the bottom, lines cut or padded at the right. For the alternate
     * screen, whose full-screen program redraws on the size change anyway.
     */
    fun resizeSimple(newColumns: Int, newRows: Int, marks: List<Mark>) {
        if (newColumns == columns) {
            for (index in newRows until rows) keepSpare(lines[index])
            val next = Array(newRows) { index -> if (index < rows) lines[index] else freshLine() }
            rows = newRows
            lines = next
            scratch = arrayOfNulls(newRows)
            for (mark in marks) mark.clamp(newColumns, newRows)
            return
        }
        val next = Array(newRows) { index ->
            val line = TerminalLine(newColumns)
            if (index < rows) {
                val old = lines[index]
                val keep = minOf(newColumns, old.columns)
                old.codes.copyInto(line.codes, 0, 0, keep)
                old.styles.copyInto(line.styles, 0, 0, keep)
                line.copyMarksFrom(old, keep)
                if (keep < old.columns && line.styles[keep - 1] and CellStyle.WIDE != 0L) line.blank(keep - 1, 0L)
            }
            line
        }
        install(newColumns, newRows, next, emptyList())
        for (mark in marks) mark.clamp(newColumns, newRows)
    }

    /**
     * Resizes the main screen. The first mark is the cursor, which stays on the screen; the others (the saved cursor)
     * move with the text. A new width reflows; a new height alone moves the boundary between screen and scrollback.
     */
    fun resize(newColumns: Int, newRows: Int, marks: List<Mark>) {
        for (mark in marks) mark.clamp(columns, rows)
        if (newColumns == columns) resizeRows(newRows, marks) else reflow(newColumns, newRows, marks)
        for (mark in marks) mark.clamp(newColumns, newRows)
    }

    /** The last row that holds output or a mark: rows below it are blank and may go. */
    private fun lastUsedRow(marks: List<Mark>): Int {
        var last = marks.maxOf { it.row }
        for (index in rows - 1 downTo last + 1) {
            if (!lines[index].isBlank()) {
                last = index
                break
            }
        }
        return last
    }

    /**
     * Only the height changed, as when the keyboard shows or hides: lines keep their objects and their wrapping. A
     * shorter screen moves its top rows into the scrollback, a taller one takes rows back from it, as the reflow does.
     */
    private fun resizeRows(newRows: Int, marks: List<Mark>) {
        val used = lastUsedRow(marks) + 1
        val cursor = marks.first()
        val next: Array<TerminalLine>
        val moved: Int
        if (newRows < rows) {
            val shift = (used - newRows).coerceAtLeast(0).coerceAtMost(cursor.row)
            for (index in 0 until shift) pushHistory(lines[index])
            for (index in shift + newRows until rows) keepSpare(lines[index])
            next = Array(newRows) { index -> lines[shift + index] }
            moved = -shift
        } else {
            val pull = minOf(historySize, newRows - used).coerceAtLeast(0)
            val pulled = Array(pull) { popHistory() }
            for (index in newRows - pull until rows) keepSpare(lines[index])
            next = Array(newRows) { index ->
                when {
                    index < pull -> pulled[pull - 1 - index]
                    index - pull < rows -> lines[index - pull]
                    else -> freshLine()
                }
            }
            moved = pull
        }
        rows = newRows
        lines = next
        scratch = arrayOfNulls(newRows)
        for (mark in marks) mark.row += moved
    }

    /**
     * Resizes with reflow: soft-wrapped lines are joined into the lines the program wrote and wrapped again at the
     * new width, the scrollback included, so a rotation keeps the output readable. The screen then shows the last
     * rows that hold output or the cursor; rows above it go to the scrollback.
     */
    private fun reflow(newColumns: Int, newRows: Int, marks: List<Mark>) {
        val lastRow = lastUsedRow(marks)
        val physical = ArrayList<TerminalLine>(historySize + lastRow + 1)
        for (index in 0 until historySize) physical += historyLine(index)
        for (index in 0..lastRow) physical += lines[index]

        val out = ArrayList<TerminalLine>(physical.size)
        val writer = Rewrapper(newColumns, out, marks.size)
        // A pending wrap means the mark is logically after the last cell, where the next character goes.
        val markLine = IntArray(marks.size) { historySize + marks[it].row }
        val markAt = IntArray(marks.size) { marks[it].column + if (marks[it].pendingWrap) 1 else 0 }
        var start = 0
        while (start < physical.size) {
            var end = start
            while (end < physical.size - 1 && physical[end].isWrapped) end++
            writer.startLogicalLine()
            for (index in start..end) {
                val line = physical[index]
                val length = if (index < end) line.columns else contentLength(line)
                var limit = length
                for (m in marks.indices) if (markLine[m] == index) limit = maxOf(limit, minOf(markAt[m], line.columns))
                for (column in 0 until limit) {
                    for (m in marks.indices) if (markLine[m] == index && markAt[m] == column) writer.markPending(m)
                    writer.copyCell(line, column)
                }
                for (m in marks.indices) if (markLine[m] == index && markAt[m] >= limit) writer.markPending(m)
            }
            writer.placePending()
            start = end + 1
        }

        val total = out.size
        val cursorOut = writer.line[0].coerceAtLeast(0)
        var top = (total - newRows).coerceAtLeast(0)
        if (cursorOut < top) top = cursorOut
        val screen = Array(newRows) { index -> out.getOrNull(top + index) ?: TerminalLine(newColumns) }
        install(newColumns, newRows, screen, out.subList(0, top))
        for ((m, mark) in marks.withIndex()) {
            mark.row = writer.line[m] - top
            mark.column = writer.column[m]
            mark.pendingWrap = writer.pendingWrap[m]
        }
    }

    private fun install(newColumns: Int, newRows: Int, screen: Array<TerminalLine>, newHistory: List<TerminalLine>) {
        columns = newColumns
        rows = newRows
        lines = screen
        scratch = arrayOfNulls(newRows)
        spare.clear()
        clearHistory()
        historyLimit = historyLimitFor(newColumns)
        val keep = minOf(newHistory.size, historyLimit)
        for (index in newHistory.size - keep until newHistory.size) pushHistory(newHistory[index])
    }

    private fun contentLength(line: TerminalLine): Int {
        for (column in line.columns - 1 downTo 0) {
            val style = line.styles[column]
            if (style and CellStyle.WRAP_PAD != 0L) continue
            if (line.codes[column] != 0 || style != 0L || line.hasMarks(column)) return column + 1
        }
        return 0
    }

    /** A place on the screen that a resize carries along: the cursor, or a saved cursor. */
    class Mark(var row: Int, var column: Int, var pendingWrap: Boolean) {
        fun clamp(columns: Int, rows: Int) {
            row = row.coerceIn(0, rows - 1)
            column = column.coerceIn(0, columns - 1)
        }
    }

    /** Writes cells into new lines of the new width, wrapping where they no longer fit. */
    private class Rewrapper(private val columns: Int, private val out: MutableList<TerminalLine>, marks: Int) {
        private var current = TerminalLine(columns)
        private var at = 0

        /** The source line being copied and the next of its mark pairs, so its marks are walked once. */
        private var source: TerminalLine? = null
        private var sourcePair = 0
        private val pending = BooleanArray(marks)
        val line = IntArray(marks) { -1 }
        val column = IntArray(marks)
        val pendingWrap = BooleanArray(marks)

        fun startLogicalLine() {
            current = TerminalLine(columns)
            out += current
            at = 0
        }

        fun markPending(mark: Int) {
            pending[mark] = true
        }

        fun copyCell(source: TerminalLine, sourceColumn: Int) {
            val style = source.styles[sourceColumn]
            if (style and (CellStyle.WRAP_PAD or CellStyle.WIDE_TAIL) != 0L) return
            val width = if (style and CellStyle.WIDE != 0L && columns >= 2) 2 else 1
            if (at + width > columns) {
                if (at < columns) current.styles[at] = CellStyle.WRAP_PAD
                current.isWrapped = true
                current = TerminalLine(columns)
                out += current
                at = 0
            }
            for (m in pending.indices) {
                if (pending[m]) {
                    line[m] = out.size - 1
                    column[m] = at
                    pending[m] = false
                }
            }
            if (width == 2) {
                current.put(at, source.codes[sourceColumn], style)
                current.put(at + 1, 0, (style and CellStyle.WIDE.inv()) or CellStyle.WIDE_TAIL)
            } else {
                current.put(at, source.codes[sourceColumn], style and CellStyle.LAYOUT_FLAGS.inv())
            }
            if (source.hasAnyMarks) copyMarks(source, sourceColumn)
            at += width
        }

        /** Copies the marks of [sourceColumn]; the columns of one source line come in increasing order. */
        private fun copyMarks(line: TerminalLine, sourceColumn: Int) {
            if (line !== source) {
                source = line
                sourcePair = 0
            }
            val pairs = line.markPairs
            while (sourcePair < pairs && line.markColumn(sourcePair) < sourceColumn) sourcePair++
            while (sourcePair < pairs && line.markColumn(sourcePair) == sourceColumn) {
                current.addMark(at, line.markValue(sourcePair))
                sourcePair++
            }
        }

        /** A mark after the last cell of the line goes where the next cell would. */
        fun placePending() {
            for (m in pending.indices) {
                if (!pending[m]) continue
                pending[m] = false
                line[m] = out.size - 1
                if (at >= columns) {
                    column[m] = columns - 1
                    pendingWrap[m] = true
                } else {
                    column[m] = at
                }
            }
        }
    }
}

/** What DECSC saves: place, pen, character sets and origin mode. Autowrap is not saved, as in xterm. */
internal class SavedCursor(
    var row: Int,
    var column: Int,
    var pendingWrap: Boolean,
    val pen: Long,
    val charsets: IntArray,
    val shift: Int,
    val originMode: Boolean,
)
