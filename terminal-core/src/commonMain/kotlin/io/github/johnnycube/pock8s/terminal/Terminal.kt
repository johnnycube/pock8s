package io.github.johnnycube.pock8s.terminal

/**
 * What the terminal hands back to its owner. Every method has an empty default. All of them are called on the thread
 * that writes, from inside [Terminal.write]: the reports of one write arrive in one [reply] call of at most
 * [TerminalLimits.MAX_REPLY_BYTES_PER_WRITE] bytes (reports past that are dropped), and the bell rings at most once per
 * write. A host that writes the reply to the session or plays a sound should hand that work off and not block, for
 * example to a bounded queue that drops reports when it is full, and debounce the bell across writes.
 *
 * The only bytes the terminal ever sends to the program are fixed reports (device attributes, status, cursor position,
 * terminal parameters): numbers the terminal makes itself, never text the program sent, so a program cannot type into
 * the shell through a report.
 */
interface TerminalHost {
    /** A report for the program. Write it to the session's standard input. */
    fun reply(bytes: ByteArray) {}

    fun bell() {}

    /**
     * A program asked to set the clipboard (OSC 52). The terminal never does; the UI may say that it refused. The
     * content is not passed on: the terminal never keeps the payload of an OSC string.
     */
    fun clipboardWriteRefused() {}
}

/** The cursor shape a program asked for with DECSCUSR. */
enum class CursorShape { Block, Underline, Bar }

/**
 * A VT100 and xterm subset in pure Kotlin: bytes from the program in, a grid of cells out. See docs/decisions/0004 for
 * what is supported and what is left out on purpose.
 *
 * Not thread safe. Write, resize and read on one thread, or under one lock; a renderer compares [generation] to know
 * when to draw again.
 */
class Terminal(
    columns: Int = 80,
    rows: Int = 24,
    scrollbackLines: Int = TerminalLimits.DEFAULT_SCROLLBACK,
    private val host: TerminalHost = object : TerminalHost {},
) {
    init {
        requireSize(columns, rows)
        require(scrollbackLines in 0..TerminalLimits.MAX_SCROLLBACK) {
            "scrollback of $scrollbackLines lines is not 0 to ${TerminalLimits.MAX_SCROLLBACK}"
        }
    }

    var columns: Int = columns
        private set
    var rows: Int = rows
        private set

    private val main = ScreenBuffer(columns, rows, scrollbackLines)
    private val alternate = ScreenBuffer(columns, rows, 0)
    private var screen = main

    private val decoder = Utf8Decoder()
    private val parser = AnsiParser(Handler())

    private var row = 0
    private var column = 0
    private var pendingWrap = false
    private var pen = 0L
    private val charsets = IntArray(4)
    private var shift = 0
    private var singleShift = -1
    private var lastPrinted = -1
    private var top = 0
    private var bottom = rows - 1
    private var tabStops = defaultTabs(columns, BooleanArray(0))

    private var autowrap = true
    private var originMode = false
    private var insertMode = false
    private var newLineMode = false
    private var applicationCursorKeys = false
    private var applicationKeypad = false
    private var bracketedPaste = false

    /** Counts changes, so a renderer knows when to draw again. */
    var generation: Long = 0
        private set

    val cursorRow: Int get() = row
    val cursorColumn: Int get() = column

    /** DECTCEM: false while a program has hidden the cursor, as `vi` does while it redraws. */
    var isCursorVisible: Boolean = true
        private set
    var cursorShape: CursorShape = CursorShape.Block
        private set
    var isCursorBlinking: Boolean = true
        private set

    /** DECSCNM: the whole screen in reverse video. */
    var isReverseVideo: Boolean = false
        private set

    val isAlternateScreen: Boolean get() = screen === alternate

    /** Lines in the scrollback of the screen in view; the alternate screen has none. */
    val scrollbackSize: Int get() = screen.historySize

    /**
     * Lines that left the top of the main screen since the terminal was made. It goes on when the scrollback is full or
     * erased, so with a row of the screen it names a line of the output for good, until a resize wraps the lines anew.
     */
    val scrolledOffLines: Long get() = main.pushedLines

    /** The modes the key encoder needs. */
    val inputModes: InputModes
        get() = InputModes(applicationCursorKeys, applicationKeypad, bracketedPaste, newLineMode)

    /**
     * A line of the screen in view: 0 until [rows] on the screen, -[scrollbackSize] until 0 in the scrollback, -1 the
     * newest. The terminal reuses line objects as it scrolls, so read a line right away.
     */
    fun line(index: Int): TerminalLine {
        require(index in -scrollbackSize until rows) { "line $index is not in -$scrollbackSize until $rows" }
        return if (index >= 0) screen.lines[index] else screen.historyLine(screen.historySize + index)
    }

    /** The screen as text, one line per row, trailing blanks cut. For tests and copy. */
    fun screenText(): String = (0 until rows).joinToString("\n") { screen.lines[it].toText() }

    fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) { "range $offset+$length outside ${bytes.size}" }
        val end = offset + length
        var index = offset
        while (index < end) {
            val byte = bytes[index].toInt() and 0xFF
            if (byte < 0x80 && decoder.isIdle) {
                parser.advance(byte)
                index++
                continue
            }
            val codePoint = decoder.decode(byte)
            if (codePoint >= 0) parser.advance(codePoint)
            if (!decoder.replay) index++
        }
        flushReplies()
        if (bellPending) {
            bellPending = false
            host.bell()
        }
        generation++
    }

    fun write(text: String) {
        write(text.encodeToByteArray())
    }

    /**
     * Changes the size. The main screen reflows its lines and scrollback to the new width; the alternate screen is cut
     * or padded, since its program redraws after the size change. Margins go back to the full screen.
     */
    fun resize(columns: Int, rows: Int) {
        requireSize(columns, rows)
        if (columns == this.columns && rows == this.rows) return
        val cursor = ScreenBuffer.Mark(row, column, pendingWrap)
        // The main screen's own cursor is the live one while it is shown, else the one 1049 saved. Its saved cursor
        // moves with the text as well, so a later DECRC or a resize never finds a row that is gone.
        val mainSaved = main.saved?.let { ScreenBuffer.Mark(it.row, it.column, it.pendingWrap) }
        val altSaved = alternate.saved?.let { ScreenBuffer.Mark(it.row, it.column, it.pendingWrap) }
        if (screen === main) {
            main.resize(columns, rows, listOfNotNull(cursor, mainSaved))
            alternate.resizeSimple(columns, rows, listOfNotNull(altSaved))
        } else {
            val mainCursor = mainSaved ?: ScreenBuffer.Mark(0, 0, false)
            main.resize(columns, rows, listOf(mainCursor))
            alternate.resizeSimple(columns, rows, listOfNotNull(cursor, altSaved))
            cursor.pendingWrap = false
        }
        row = cursor.row
        column = cursor.column
        pendingWrap = cursor.pendingWrap
        main.saved?.moveTo(mainSaved!!)
        alternate.saved?.moveTo(altSaved!!)
        tabStops = defaultTabs(columns, tabStops.copyOf(minOf(columns, this.columns)))
        this.columns = columns
        this.rows = rows
        top = 0
        bottom = rows - 1
        generation++
    }

    /** RIS: everything back to the start, the scrollback kept. */
    fun reset() {
        parser.reset()
        decoder.reset()
        fullReset()
        generation++
    }

    private fun fullReset() {
        if (screen === alternate) screen = main
        main.clear(0L)
        alternate.clear(0L)
        main.saved = null
        alternate.saved = null
        softReset()
        row = 0
        column = 0
        tabStops = defaultTabs(columns, BooleanArray(0))
        newLineMode = false
        applicationKeypad = false
        bracketedPaste = false
        isReverseVideo = false
        cursorShape = CursorShape.Block
        isCursorBlinking = true
        lastPrinted = -1
    }

    /** DECSTR. */
    private fun softReset() {
        isCursorVisible = true
        insertMode = false
        originMode = false
        autowrap = true
        applicationCursorKeys = false
        top = 0
        bottom = rows - 1
        pen = 0L
        charsets.fill(CHARSET_ASCII)
        shift = 0
        singleShift = -1
        pendingWrap = false
        screen.saved = null
    }

    // ---- Printing ----

    private fun print(codePoint: Int) {
        var code = codePoint
        val set = charsets[if (singleShift >= 0) singleShift else shift]
        singleShift = -1
        if (set != CHARSET_ASCII && code < 0x80) code = mapCharset(set, code)
        printMapped(code)
    }

    private fun printMapped(code: Int) {
        val width = UnicodeWidth.of(code)
        if (width == 0) {
            combine(code)
            return
        }
        val columns = columns
        if (width == 2 && columns < 2) return
        if (pendingWrap) {
            pendingWrap = false
            if (autowrap) wrap()
        }
        if (width == 2 && column == columns - 1) {
            if (autowrap) {
                val line = screen.lines[row]
                line.splitWideAt(column, line.styles[column] and CellStyle.LAYOUT_FLAGS.inv())
                line.put(column, 0, CellStyle.erase(CellStyle(pen)).bits or CellStyle.WRAP_PAD)
                wrap()
            } else {
                column = columns - 2
            }
        }
        val line = screen.lines[row]
        if (insertMode) line.insertBlanks(column, width, CellStyle.erase(CellStyle(pen)).bits)
        val blank = CellStyle.erase(CellStyle(pen)).bits
        line.splitWideAt(column, blank)
        line.splitWideAt(column + width, blank)
        if (width == 2) {
            line.put(column, code, pen or CellStyle.WIDE)
            line.put(column + 1, 0, pen or CellStyle.WIDE_TAIL)
        } else {
            line.put(column, code, pen)
        }
        lastPrinted = code
        column += width
        if (column >= columns) {
            column = columns - 1
            pendingWrap = autowrap
        }
    }

    /**
     * REP repeats at most to the end of the line, as ncurses never asks for more, so a few bytes of input never do more
     * than one line's worth of work.
     */
    private fun repeatLast(count: Int) {
        val width = UnicodeWidth.of(lastPrinted).coerceAtLeast(1)
        val left = if (pendingWrap) columns else columns - column
        repeat(count.coerceAtMost(((left + width - 1) / width).coerceAtLeast(1))) { printMapped(lastPrinted) }
    }

    private fun combine(mark: Int) {
        var target = if (pendingWrap) column else column - 1
        if (target < 0) return
        val line = screen.lines[row]
        if (line.styles[target] and CellStyle.WIDE_TAIL != 0L) target--
        if (target < 0) return
        line.addMark(target, mark)
    }

    private fun wrap() {
        screen.lines[row].isWrapped = true
        column = 0
        index()
    }

    // ---- Cursor and scrolling ----

    /** IND and LF: down one row, scrolling the region when the cursor is on its bottom margin. */
    private fun index() {
        pendingWrap = false
        when {
            row == bottom -> scrollUp(1)
            row < rows - 1 -> row++
        }
    }

    private fun reverseIndex() {
        pendingWrap = false
        when {
            row == top -> screen.scrollDown(top, bottom, 1, eraseStyle())
            row > 0 -> row--
        }
    }

    /** The scrollback keeps what leaves the top of the main screen, when the region starts at the top. */
    private fun scrollUp(count: Int) {
        screen.scrollUp(top, bottom, count, eraseStyle(), save = top == 0 && screen === main)
    }

    private fun eraseStyle(): Long = CellStyle.erase(CellStyle(pen)).bits

    private fun moveTo(targetRow: Int, targetColumn: Int) {
        pendingWrap = false
        column = targetColumn.coerceIn(0, columns - 1)
        row = if (originMode) (targetRow + top).coerceIn(top, bottom) else targetRow.coerceIn(0, rows - 1)
    }

    private fun cursorUp(count: Int) {
        pendingWrap = false
        val limit = if (row >= top) top else 0
        row = (row - count).coerceAtLeast(limit)
    }

    private fun cursorDown(count: Int) {
        pendingWrap = false
        val limit = if (row <= bottom) bottom else rows - 1
        row = (row + count).coerceAtMost(limit)
    }

    private fun cursorForward(count: Int) {
        pendingWrap = false
        column = (column + count).coerceAtMost(columns - 1)
    }

    private fun cursorBackward(count: Int) {
        pendingWrap = false
        column = (column - count).coerceAtLeast(0)
    }

    private fun tabForward(count: Int) {
        repeat(count.coerceAtMost(columns)) {
            var next = column + 1
            while (next < columns - 1 && !tabStops[next]) next++
            column = next.coerceAtMost(columns - 1)
        }
    }

    private fun tabBackward(count: Int) {
        pendingWrap = false
        repeat(count.coerceAtMost(columns)) {
            var previous = column - 1
            while (previous > 0 && !tabStops[previous]) previous--
            column = previous.coerceAtLeast(0)
        }
    }

    // ---- Erasing and editing ----

    private fun eraseInDisplay(mode: Int) {
        val style = eraseStyle()
        pendingWrap = false
        when (mode) {
            0 -> {
                eraseInLine(0)
                for (index in row + 1 until rows) screen.lines[index].reset(columns, style)
            }
            1 -> {
                for (index in 0 until row) screen.lines[index].reset(columns, style)
                eraseInLine(1)
            }
            2 -> screen.clear(style)
            3 -> screen.clearHistory()
        }
    }

    private fun eraseInLine(mode: Int) {
        val line = screen.lines[row]
        val style = eraseStyle()
        pendingWrap = false
        when (mode) {
            0 -> {
                line.erase(column, columns, style)
                line.isWrapped = false
            }
            1 -> line.erase(0, column + 1, style)
            2 -> {
                line.erase(0, columns, style)
                line.isWrapped = false
            }
        }
    }

    private fun insertLines(count: Int) {
        if (row < top || row > bottom) return
        screen.scrollDown(row, bottom, count, eraseStyle())
        column = 0
        pendingWrap = false
    }

    private fun deleteLines(count: Int) {
        if (row < top || row > bottom) return
        screen.scrollUp(row, bottom, count, eraseStyle(), save = false)
        column = 0
        pendingWrap = false
    }

    private fun screenAlignment() {
        top = 0
        bottom = rows - 1
        for (line in screen.lines) {
            line.reset(columns, 0L)
            line.codes.fill('E'.code)
        }
        moveTo(0, 0)
    }

    // ---- Modes ----

    private fun setMode(params: CsiParams, prefix: Int, on: Boolean) {
        for (index in 0 until maxOf(params.count, 1)) {
            val mode = params.raw(index)
            if (prefix == '?'.code) {
                setPrivateMode(mode, on)
            } else if (prefix == 0) {
                setAnsiMode(mode, on)
            }
        }
    }

    private fun setAnsiMode(mode: Int, on: Boolean) {
        when (mode) {
            4 -> insertMode = on
            20 -> newLineMode = on
        }
    }

    private fun setPrivateMode(mode: Int, on: Boolean) {
        when (mode) {
            1 -> applicationCursorKeys = on
            5 -> isReverseVideo = on
            6 -> {
                originMode = on
                moveTo(0, 0)
            }
            7 -> {
                autowrap = on
                if (!on) pendingWrap = false
            }
            12 -> isCursorBlinking = on
            25 -> isCursorVisible = on
            47 -> switchScreen(on, clearOnEnter = false, clearOnLeave = false)
            66 -> applicationKeypad = on
            1047 -> switchScreen(on, clearOnEnter = false, clearOnLeave = true)
            1048 -> if (on) saveCursor() else restoreCursor()
            1049 -> if (on) {
                if (screen === main) saveCursor()
                switchScreen(true, clearOnEnter = true, clearOnLeave = false)
            } else if (screen === alternate) {
                switchScreen(false, clearOnEnter = false, clearOnLeave = false)
                restoreCursor()
            }
            2004 -> bracketedPaste = on
            // 3 (132 columns), 1000 to 1006 (mouse), 1004 (focus) and the rest: the size is the app's, there is no
            // mouse reporting yet, so these are ignored.
        }
    }

    private fun switchScreen(toAlternate: Boolean, clearOnEnter: Boolean, clearOnLeave: Boolean) {
        if (toAlternate == (screen === alternate)) return
        if (toAlternate) {
            screen = alternate
            if (clearOnEnter) alternate.clear(eraseStyle())
        } else {
            if (clearOnLeave) alternate.clear(eraseStyle())
            screen = main
        }
        pendingWrap = false
    }

    private fun saveCursor() {
        screen.saved = SavedCursor(row, column, pendingWrap, pen, charsets.copyOf(), shift, originMode)
    }

    private fun restoreCursor() {
        val saved = screen.saved
        if (saved == null) {
            pen = 0L
            charsets.fill(CHARSET_ASCII)
            shift = 0
            originMode = false
            moveTo(0, 0)
            return
        }
        pen = saved.pen
        saved.charsets.copyInto(charsets)
        shift = saved.shift
        originMode = saved.originMode
        // In origin mode the cursor stays inside the margins, which may have moved since DECSC, as xterm does.
        row = if (originMode) saved.row.coerceIn(top, bottom) else saved.row.coerceIn(0, rows - 1)
        column = saved.column.coerceIn(0, columns - 1)
        pendingWrap = saved.pendingWrap && autowrap
    }

    private fun setMargins(params: CsiParams) {
        val newTop = params.get(0, 1) - 1
        val newBottom = (params.get(1, rows) - 1).coerceAtMost(rows - 1)
        if (newTop >= newBottom) return
        top = newTop
        bottom = newBottom
        moveTo(0, 0)
    }

    // ---- SGR ----

    private fun selectGraphicRendition(params: CsiParams) {
        if (params.count == 0) {
            pen = 0L
            return
        }
        var style = CellStyle(pen)
        var index = 0
        while (index < params.count) {
            when (val code = params.raw(index)) {
                0 -> style = CellStyle.Default
                1 -> style = style.with(CellStyle.BOLD, true)
                2 -> style = style.with(CellStyle.DIM, true)
                3 -> style = style.with(CellStyle.ITALIC, true)
                4 -> style = style.with(CellStyle.UNDERLINE, !params.isSub(index + 1) || params.raw(index + 1) != 0)
                5, 6 -> style = style.with(CellStyle.BLINK, true)
                7 -> style = style.with(CellStyle.INVERSE, true)
                8 -> style = style.with(CellStyle.INVISIBLE, true)
                9 -> style = style.with(CellStyle.STRIKE, true)
                21 -> style = style.with(CellStyle.UNDERLINE, true)
                22 -> style = style.with(CellStyle.BOLD, false).with(CellStyle.DIM, false)
                23 -> style = style.with(CellStyle.ITALIC, false)
                24 -> style = style.with(CellStyle.UNDERLINE, false)
                25 -> style = style.with(CellStyle.BLINK, false)
                27 -> style = style.with(CellStyle.INVERSE, false)
                28 -> style = style.with(CellStyle.INVISIBLE, false)
                29 -> style = style.with(CellStyle.STRIKE, false)
                in 30..37 -> style = style.withForeground(TerminalColor.indexed(code - 30))
                39 -> style = style.withForeground(TerminalColor.Default)
                in 40..47 -> style = style.withBackground(TerminalColor.indexed(code - 40))
                49 -> style = style.withBackground(TerminalColor.Default)
                in 90..97 -> style = style.withForeground(TerminalColor.indexed(code - 90 + 8))
                in 100..107 -> style = style.withBackground(TerminalColor.indexed(code - 100 + 8))
                38, 48, 58 -> {
                    val color = extendedColor(params, index)
                    index = extendedEnd
                    if (color != NO_COLOR) {
                        when (code) {
                            38 -> style = style.withForeground(TerminalColor(color))
                            48 -> style = style.withBackground(TerminalColor(color))
                            // 58 is the underline colour: read so its parameters are skipped, not drawn.
                        }
                    }
                }
            }
            index++
            while (index < params.count && params.isSub(index)) index++
        }
        pen = style.bits and CellStyle.LAYOUT_FLAGS.inv()
    }

    /** Set by [extendedColor]: the last parameter index the colour used. */
    private var extendedEnd = 0

    /** The colour's bits, or [NO_COLOR]. Not a nullable [TerminalColor], which would box on every coloured cell run. */
    private fun extendedColor(params: CsiParams, index: Int): Int {
        if (params.isSub(index + 1)) {
            var end = index + 1
            while (end + 1 < params.count && params.isSub(end + 1)) end++
            extendedEnd = end
            val values = end - index - 1
            return when (params.raw(index + 1)) {
                5 -> if (values >= 1) indexedColor(params.raw(index + 2)) else NO_COLOR
                // 38:2:<colour space>:r:g:b, and the common 38:2:r:g:b without the colour space.
                2 -> if (values >= 3) rgbColor(params.raw(end - 2), params.raw(end - 1), params.raw(end)) else NO_COLOR
                else -> NO_COLOR
            }
        }
        return when (params.raw(index + 1)) {
            5 -> {
                extendedEnd = (index + 2).coerceAtMost(params.count - 1)
                if (index + 2 < params.count) indexedColor(params.raw(index + 2)) else NO_COLOR
            }
            2 -> {
                extendedEnd = (index + 4).coerceAtMost(params.count - 1)
                if (index + 4 < params.count) rgbColor(params.raw(index + 2), params.raw(index + 3), params.raw(index + 4)) else NO_COLOR
            }
            else -> {
                extendedEnd = params.count - 1
                NO_COLOR
            }
        }
    }

    private fun indexedColor(value: Int): Int = if (value in 0..255) TerminalColor.indexed(value).bits else NO_COLOR

    private fun rgbColor(red: Int, green: Int, blue: Int): Int =
        if (red in 0..255 && green in 0..255 && blue in 0..255) TerminalColor.rgb(red, green, blue).bits else NO_COLOR

    // ---- Reports ----

    private val pendingReply = StringBuilder()
    private var repliesFull = false
    private var bellPending = false

    /** Queues a report (ASCII, so one byte per char). Once one does not fit, the rest of the write's reports are dropped. */
    private fun reply(text: String) {
        if (repliesFull) return
        if (pendingReply.length + text.length > TerminalLimits.MAX_REPLY_BYTES_PER_WRITE) {
            repliesFull = true
            return
        }
        pendingReply.append(text)
    }

    private fun flushReplies() {
        repliesFull = false
        if (pendingReply.isEmpty()) return
        val bytes = pendingReply.toString().encodeToByteArray()
        pendingReply.clear()
        host.reply(bytes)
    }

    private fun deviceStatusReport(params: CsiParams, prefix: Int) {
        when {
            prefix == 0 && params.raw(0) == 5 -> reply("\u001b[0n")
            params.raw(0) == 6 && (prefix == 0 || prefix == '?'.code) -> {
                val reportedRow = (if (originMode) row - top + 1 else row + 1).coerceAtLeast(1)
                val marker = if (prefix == 0) "" else "?"
                reply("\u001b[$marker$reportedRow;${column + 1}R")
            }
        }
    }

    // ---- Dispatch ----

    private fun execute(code: Int) {
        when (code) {
            0x07 -> bellPending = true
            0x08 -> {
                pendingWrap = false
                if (column > 0) column--
            }
            0x09 -> tabForward(1)
            0x0A, 0x0B, 0x0C -> {
                index()
                if (newLineMode) column = 0
            }
            0x0D -> {
                pendingWrap = false
                column = 0
            }
            0x0E -> shift = 1
            0x0F -> shift = 0
            0x84 -> index()
            0x85 -> {
                index()
                column = 0
            }
            0x88 -> tabStops[column] = true
            0x8D -> reverseIndex()
            0x8E -> singleShift = 2
            0x8F -> singleShift = 3
        }
    }

    private fun escDispatch(intermediates: Int, final: Int) {
        when (intermediates) {
            0 -> when (final.toChar()) {
                '7' -> saveCursor()
                '8' -> restoreCursor()
                'D' -> index()
                'E' -> {
                    index()
                    column = 0
                }
                'H' -> tabStops[column] = true
                'M' -> reverseIndex()
                'N' -> singleShift = 2
                'O' -> singleShift = 3
                'n' -> shift = 2
                'o' -> shift = 3
                'c' -> fullReset()
                '=' -> applicationKeypad = true
                '>' -> applicationKeypad = false
            }
            '#'.code -> if (final == '8'.code) screenAlignment()
            '('.code, ')'.code, '*'.code, '+'.code -> {
                val set = when (final.toChar()) {
                    'B' -> CHARSET_ASCII
                    '0' -> CHARSET_DEC_GRAPHICS
                    'A' -> CHARSET_UK
                    else -> return
                }
                charsets[intermediates - '('.code] = set
            }
        }
    }

    private fun csiDispatch(params: CsiParams, prefix: Int, intermediates: Int, final: Int) {
        if (intermediates != 0) {
            csiWithIntermediate(params, prefix, intermediates, final)
            return
        }
        if (prefix != 0) {
            when (final.toChar()) {
                'h' -> setMode(params, prefix, true)
                'l' -> setMode(params, prefix, false)
                'n' -> deviceStatusReport(params, prefix)
                'c' -> if (prefix == '>'.code && params.raw(0) == 0) reply("\u001b[>0;0;0c")
                'J' -> if (prefix == '?'.code) eraseInDisplay(params.raw(0))
                'K' -> if (prefix == '?'.code) eraseInLine(params.raw(0))
            }
            return
        }
        val first = params.get(0, 1)
        when (final.toChar()) {
            '@' -> {
                pendingWrap = false
                screen.lines[row].insertBlanks(column, first, eraseStyle())
            }
            'A' -> cursorUp(first)
            'B', 'e' -> cursorDown(first)
            'C', 'a' -> cursorForward(first)
            'D' -> cursorBackward(first)
            'E' -> {
                cursorDown(first)
                column = 0
            }
            'F' -> {
                cursorUp(first)
                column = 0
            }
            'G', '`' -> {
                pendingWrap = false
                column = (first - 1).coerceIn(0, columns - 1)
            }
            'H', 'f' -> moveTo(first - 1, params.get(1, 1) - 1)
            'I' -> tabForward(first)
            'J' -> eraseInDisplay(params.raw(0))
            'K' -> eraseInLine(params.raw(0))
            'L' -> insertLines(first)
            'M' -> deleteLines(first)
            'P' -> {
                pendingWrap = false
                screen.lines[row].deleteCells(column, first, eraseStyle())
            }
            'S' -> scrollUp(first)
            'T' -> screen.scrollDown(top, bottom, first, eraseStyle())
            'X' -> {
                pendingWrap = false
                screen.lines[row].erase(column, column + first, eraseStyle())
            }
            'Z' -> tabBackward(first)
            'b' -> if (lastPrinted >= 0) repeatLast(first)
            'c' -> if (params.raw(0) == 0) reply(DEVICE_ATTRIBUTES)
            'd' -> moveTo(first - 1, column)
            'g' -> when (params.raw(0)) {
                0 -> tabStops[column] = false
                3 -> tabStops.fill(false)
            }
            'h' -> setMode(params, 0, true)
            'l' -> setMode(params, 0, false)
            'm' -> selectGraphicRendition(params)
            'n' -> deviceStatusReport(params, 0)
            'r' -> setMargins(params)
            's' -> saveCursor()
            'u' -> restoreCursor()
            'x' -> when (params.raw(0)) {
                0 -> reply("\u001b[2;1;1;112;112;1;0x")
                1 -> reply("\u001b[3;1;1;112;112;1;0x")
            }
            // 't' (window operations) is ignored as a whole: no title or size report, so no report can echo text.
        }
    }

    private fun csiWithIntermediate(params: CsiParams, prefix: Int, intermediates: Int, final: Int) {
        if (prefix != 0) return
        when {
            intermediates == ' '.code && final == 'q'.code -> {
                val style = params.raw(0)
                if (style > 6) return
                cursorShape = when (style) {
                    0, 1, 2 -> CursorShape.Block
                    3, 4 -> CursorShape.Underline
                    else -> CursorShape.Bar
                }
                isCursorBlinking = style == 0 || style % 2 == 1
            }
            intermediates == '!'.code && final == 'p'.code -> softReset()
        }
    }

    private inner class Handler : ParserHandler {
        override fun print(codePoint: Int) = this@Terminal.print(codePoint)

        override fun execute(code: Int) = this@Terminal.execute(code)

        override fun csiDispatch(params: CsiParams, prefix: Int, intermediates: Int, final: Int) =
            this@Terminal.csiDispatch(params, prefix, intermediates, final)

        override fun escDispatch(intermediates: Int, final: Int) = this@Terminal.escDispatch(intermediates, final)

        override fun oscDispatch(command: Int) {
            // Titles (0, 1, 2), hyperlinks (8), colours (4, 10 to 19) and the rest are ignored: the spec's threat
            // model says the terminal ignores title and clipboard sequences, and links are never followed.
            if (command == 52) host.clipboardWriteRefused()
        }
    }

    private companion object {
        const val CHARSET_ASCII = 0
        const val CHARSET_DEC_GRAPHICS = 1
        const val CHARSET_UK = 2
        const val NO_COLOR = -1

        /** VT100 with advanced video option: what the emulator implements, and what vttest knows. */
        const val DEVICE_ATTRIBUTES = "\u001b[?1;2c"

        /** DEC Special Graphics from 0x5F to 0x7E: line drawing and a few symbols. */
        val DEC_GRAPHICS = intArrayOf(
            0x00A0, 0x25C6, 0x2592, 0x2409, 0x240C, 0x240D, 0x240A, 0x00B0, 0x00B1, 0x2424, 0x240B, 0x2518, 0x2510, 0x250C,
            0x2514, 0x253C, 0x23BA, 0x23BB, 0x2500, 0x23BC, 0x23BD, 0x251C, 0x2524, 0x2534, 0x252C, 0x2502, 0x2264, 0x2265,
            0x03C0, 0x2260, 0x00A3, 0x00B7,
        )

        fun mapCharset(set: Int, code: Int): Int = when {
            set == CHARSET_DEC_GRAPHICS && code in 0x5F..0x7E -> DEC_GRAPHICS[code - 0x5F]
            set == CHARSET_UK && code == '#'.code -> 0x00A3
            else -> code
        }

        fun defaultTabs(columns: Int, keep: BooleanArray): BooleanArray =
            BooleanArray(columns) { index -> if (index < keep.size) keep[index] else index % 8 == 0 && index > 0 }

        fun requireSize(columns: Int, rows: Int) {
            require(columns in 1..TerminalLimits.MAX_COLUMNS) { "$columns columns is not 1 to ${TerminalLimits.MAX_COLUMNS}" }
            require(rows in 1..TerminalLimits.MAX_ROWS) { "$rows rows is not 1 to ${TerminalLimits.MAX_ROWS}" }
        }
    }
}

internal fun SavedCursor.moveTo(mark: ScreenBuffer.Mark) {
    row = mark.row
    column = mark.column
    pendingWrap = mark.pendingWrap
}
