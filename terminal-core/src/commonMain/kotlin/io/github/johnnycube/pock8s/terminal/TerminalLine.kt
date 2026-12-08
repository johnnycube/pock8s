package io.github.johnnycube.pock8s.terminal

/**
 * One row of cells, on the screen or in the scrollback. Code points and styles sit in two flat arrays, so printing
 * does not allocate, and a line scrolled out of a full scrollback is cleared and used again.
 *
 * Combining marks are rare. A line that has some keeps them in one flat list of (column, mark) pairs sorted by
 * column, the marks of one cell in the order they arrived; at most [TerminalLimits.MAX_COMBINING_MARKS] per cell and
 * one per cell of the line in total, so marks can never cost more memory than the cells themselves. Printing goes left
 * to right, so a new mark is almost always appended, and the marks of a cell are found by a binary search: a line
 * full of marks costs O(log columns) per cell to print, read or reflow, not O(columns).
 *
 * Read it on the thread that writes to the [Terminal]; the terminal reuses lines as it scrolls.
 */
class TerminalLine internal constructor(columns: Int) {
    internal var codes = IntArray(columns)
    internal var styles = LongArray(columns)

    /** Pairs of column and mark, sorted by column; [markCount] pairs are used. */
    private var marks: IntArray? = null
    private var markCount = 0

    /** The number of cells. */
    val columns: Int get() = codes.size

    /** True when the text goes on in the next line because it reached the right margin (a soft wrap). */
    var isWrapped: Boolean = false
        internal set

    /** The code point in a cell, 0 for a blank cell and for the second cell of a wide character. */
    fun codePoint(column: Int): Int = codes[column]

    fun style(column: Int): CellStyle = CellStyle(styles[column])

    /** The combining marks on a cell, or null. */
    fun combiningMarks(column: Int): IntArray? {
        val count = marksOn(column)
        if (count == 0) return null
        val out = IntArray(count)
        var next = 0
        forEachMark(column) { out[next++] = it }
        return out
    }

    /** The cell as text: its character with its combining marks, a space for a blank cell, empty for a wide tail. */
    fun text(column: Int): String {
        val style = styles[column]
        if (style and CellStyle.WIDE_TAIL != 0L) return ""
        val builder = StringBuilder()
        appendCell(builder, column)
        return builder.toString()
    }

    /** The whole line as text without trailing blanks, wide tails left out. */
    fun toText(): String {
        val builder = StringBuilder()
        for (column in 0 until columns) {
            if (styles[column] and CellStyle.WIDE_TAIL != 0L) continue
            appendCell(builder, column)
        }
        return builder.trimEnd(' ').toString()
    }

    private fun appendCell(builder: StringBuilder, column: Int) {
        val code = codes[column]
        builder.appendCodePointCompat(if (code == 0) ' '.code else code)
        forEachMark(column) { builder.appendCodePointCompat(it) }
    }

    internal fun hasMarks(column: Int): Boolean = marksOn(column) > 0

    internal val hasAnyMarks: Boolean get() = markCount > 0

    /** The number of (column, mark) pairs, for a walk over all of them with [markColumn] and [markValue]. */
    internal val markPairs: Int get() = markCount

    internal fun markColumn(pair: Int): Int = marks!![pair * 2]

    internal fun markValue(pair: Int): Int = marks!![pair * 2 + 1]

    /** The index of the first pair whose column is [column] or more, [markCount] if there is none. */
    private fun firstPairFrom(column: Int): Int {
        val all = marks ?: return 0
        if (markCount == 0 || all[(markCount - 1) * 2] < column) return markCount
        var low = 0
        var high = markCount
        while (low < high) {
            val middle = (low + high) ushr 1
            if (all[middle * 2] < column) low = middle + 1 else high = middle
        }
        return low
    }

    private fun marksOn(column: Int): Int = if (markCount == 0) 0 else firstPairFrom(column + 1) - firstPairFrom(column)

    private inline fun forEachMark(column: Int, action: (Int) -> Unit) {
        val all = marks ?: return
        var pair = firstPairFrom(column)
        while (pair < markCount && all[pair * 2] == column) {
            action(all[pair * 2 + 1])
            pair++
        }
    }

    internal fun reset(columns: Int, style: Long) {
        if (codes.size != columns) {
            codes = IntArray(columns)
            styles = LongArray(columns)
        } else {
            codes.fill(0)
        }
        styles.fill(style)
        marks = null
        markCount = 0
        isWrapped = false
    }

    internal fun isBlank(): Boolean {
        if (isWrapped || markCount > 0) return false
        for (column in 0 until columns) {
            if (codes[column] != 0 || styles[column] != 0L) return false
        }
        return true
    }

    /** Writes one cell. The caller has made room and fixed any wide character it splits. */
    internal fun put(column: Int, code: Int, style: Long) {
        codes[column] = code
        styles[column] = style
        if (markCount > 0) removeMarks(column, column + 1)
    }

    internal fun addMark(column: Int, mark: Int) {
        if (markCount >= columns) return
        // After the marks the cell has already, so they stay in the order they arrived.
        val at = firstPairFrom(column + 1)
        if (at - firstPairFrom(column) >= TerminalLimits.MAX_COMBINING_MARKS) return
        var all = marks
        if (all == null || all.size < (markCount + 1) * 2) {
            val pairs = minOf(maxOf(4, markCount * 2), columns)
            all = (all ?: IntArray(0)).copyOf(pairs * 2)
            marks = all
        }
        if (at < markCount) all.copyInto(all, (at + 1) * 2, at * 2, markCount * 2)
        all[at * 2] = column
        all[at * 2 + 1] = mark
        markCount++
    }

    /** Removes the marks of columns [from] to [to], exclusive, and moves those at or after [to] by [shift]. */
    private fun removeMarks(from: Int, to: Int, shift: Int = 0) {
        val all = marks ?: return
        val start = firstPairFrom(from)
        val end = firstPairFrom(to)
        if (start == end && (shift == 0 || end == markCount)) return
        all.copyInto(all, start * 2, end * 2, markCount * 2)
        var count = markCount - (end - start)
        if (shift != 0) {
            // One shift for all the pairs after the range keeps them sorted; those pushed past the end are lost.
            var kept = start
            for (pair in start until count) {
                val moved = all[pair * 2] + shift
                if (moved !in 0 until columns) continue
                all[kept * 2] = moved
                all[kept * 2 + 1] = all[pair * 2 + 1]
                kept++
            }
            count = kept
        }
        markCount = count
        if (count == 0) marks = null
    }

    /** Blanks the cells from [from] to [to], exclusive, and the other half of a wide character the range cuts. */
    internal fun erase(from: Int, to: Int, style: Long) {
        val start = from.coerceIn(0, columns)
        val end = to.coerceIn(start, columns)
        if (start == end) return
        splitWideAt(start, style)
        splitWideAt(end, style)
        codes.fill(0, start, end)
        styles.fill(style, start, end)
        if (markCount > 0) removeMarks(start, end)
    }

    /** Inserts [count] blanks at [column]; cells pushed past the end are lost (ICH, insert mode). */
    internal fun insertBlanks(column: Int, count: Int, style: Long) {
        if (column >= columns) return
        val n = count.coerceIn(0, columns - column)
        if (n == 0) return
        splitWideAt(column, style)
        codes.copyInto(codes, column + n, column, columns - n)
        styles.copyInto(styles, column + n, column, columns - n)
        if (markCount > 0) removeMarks(column, column, shift = n)
        codes.fill(0, column, column + n)
        styles.fill(style, column, column + n)
        val last = columns - 1
        if (styles[last] and CellStyle.WIDE != 0L) blank(last, style)
    }

    /** Deletes [count] cells at [column]; blanks come in at the end (DCH). */
    internal fun deleteCells(column: Int, count: Int, style: Long) {
        if (column >= columns) return
        val n = count.coerceIn(0, columns - column)
        if (n == 0) return
        splitWideAt(column, style)
        splitWideAt(column + n, style)
        codes.copyInto(codes, column, column + n, columns)
        styles.copyInto(styles, column, column + n, columns)
        if (markCount > 0) removeMarks(column, column + n, shift = -n)
        codes.fill(0, columns - n, columns)
        styles.fill(style, columns - n, columns)
    }

    /**
     * Before cells at [column] change, a wide character that straddles the boundary between [column] - 1 and
     * [column] loses its other half, so no half of a wide character is ever left on screen.
     */
    internal fun splitWideAt(column: Int, style: Long) {
        if (column <= 0 || column >= columns) return
        if (styles[column] and CellStyle.WIDE_TAIL != 0L) {
            blank(column - 1, style)
            blank(column, style)
        }
    }

    internal fun blank(column: Int, style: Long) {
        codes[column] = 0
        styles[column] = style
        if (markCount > 0) removeMarks(column, column + 1)
    }

    /** Copies the marks of columns below [limit] from [other], in one walk over its sorted pairs. */
    internal fun copyMarksFrom(other: TerminalLine, limit: Int) {
        val all = other.marks ?: return
        for (pair in 0 until other.markCount) {
            val column = all[pair * 2]
            if (column >= limit) break
            addMark(column, all[pair * 2 + 1])
        }
    }
}

internal fun StringBuilder.appendCodePointCompat(codePoint: Int): StringBuilder {
    if (codePoint < 0x10000) {
        append(codePoint.toChar())
    } else {
        val offset = codePoint - 0x10000
        append((0xD800 + (offset shr 10)).toChar())
        append((0xDC00 + (offset and 0x3FF)).toChar())
    }
    return this
}
