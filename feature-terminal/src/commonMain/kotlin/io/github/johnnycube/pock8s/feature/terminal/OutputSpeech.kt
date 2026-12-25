package io.github.johnnycube.pock8s.feature.terminal

import io.github.johnnycube.pock8s.ui.text.UntrustedString

/** One thing a screen reader is told of the terminal, before it is put into the app's words. */
internal sealed interface Said {
    /** New output: [count] lines with text, of which [last] are said. */
    data class Lines(val count: Int, val last: List<String>) : Said

    /** The output does not rest. */
    data object StillComing : Said

    /** A program took the whole screen (`vi`, `less`, `top`). */
    data object FullScreen : Said

    data object BackAtShell : Said

    /** Output came while a sheet covered the terminal. */
    data object Missed : Said
}

/**
 * Decides what a screen reader hears of the program's output, from the pictures of the terminal in which it rested. The
 * rows after the one the cursor was on the last time are new, up to the cursor's row now. That row itself is new too when
 * its text changed, such as a question that waits for its answer, unless the user typed on it: the reader's own keyboard
 * echo said that. Nor are the rows new in which what was typed there goes on, as a long command does on a narrow screen.
 *
 * At most [maxLines] lines and [maxCharacters] characters, the newest. Nothing of a full-screen program, whose screen is
 * read line by line, and nothing while the user has scrolled back. A first picture, another size and a cleared screen
 * start over without a word. Of what came while a sheet covered the terminal it says only that there is some, once
 * ([missed]). What it answers is output of the pod: it is cleaned here, and the app's word goes first.
 */
internal class OutputSpeech(private val maxLines: Int = 4, private val maxCharacters: Int = 300) {
    /** Where the cursor was when something was last looked at: its line counted from the start, and what stood on it. */
    private class Mark(val line: Long, val text: String, val columns: Int, val rows: Int, val firstKept: Long)

    private var mark: Mark? = null
    private var fullScreen = false

    /** Keys the user typed, those of them typed before the newest picture came, and those whose line the cursor has left. */
    private var typed = 0L
    private var typedBefore = 0L
    private var typedAndLeft = 0L

    /** The newest picture that came while a sheet covered the terminal, and whether output came with one of them. */
    private var unheard: TerminalFrame? = null
    private var missed = false

    /** The user sent something to the shell. */
    fun typed() {
        typed++
    }

    /** Another picture came. What is typed from now on does not show in it. */
    fun arrived() {
        typedBefore = typed
    }

    /** The output rested at [frame], the picture that [arrived] last. */
    fun rested(frame: TerminalFrame): Said? {
        changedScreen(frame)?.let { return it }
        if (fullScreen || frame.scrolledBack > 0) return null
        val before = mark
        val now = markOf(frame)
        mark = now
        if (before == null || before.columns != now.columns || before.rows != now.rows || now.line < before.line) return null
        val typedOn = typed > typedAndLeft
        if (now.line > before.line) typedAndLeft = typedBefore
        val row = before.line - frame.scrolledOff
        val changed = when {
            typedOn -> false
            row < 0 -> before.text.isEmpty()
            else -> spoken(frame, row.toInt()) != before.text
        }
        val new = now.line - before.line + (if (changed) 1 else 0)
        val typedRows = if (typedOn) rowsUpTo(before.line, frame) else 0
        val inView = minOf(new, frame.cursorRow + 1L - typedRows).toInt()
        val above = if (typedRows > 0) 0 else (new - inView).toInt()
        val lines = (frame.cursorRow - inView + 1..frame.cursorRow).map { spoken(frame, it) }.filter { it.isNotEmpty() }
        return if (lines.isEmpty()) null else said(above, lines)
    }

    /** How many rows from the top of [frame] belong to the text on [line] or to one before it; 0 when that is out of view. */
    private fun rowsUpTo(line: Long, frame: TerminalFrame): Int {
        var start = frame.scrolledOff - frame.startsAbove
        for (row in 0..frame.cursorRow) {
            if (row > 0 && !frame.lines[row - 1].goesOn) start = frame.scrolledOff + row
            if (start > line) return row
        }
        return frame.cursorRow + 1
    }

    /** The output has not rested for long. */
    fun flooding(frame: TerminalFrame): Said? =
        changedScreen(frame) ?: Said.StillComing.takeUnless { fullScreen || frame.scrolledBack > 0 }

    /** [frame] is there while a sheet covers the terminal, so nothing can be said of it. */
    fun unheard(frame: TerminalFrame) {
        val last = unheard
        unheard = frame
        // Another width starts over, so what came before it is looked at first.
        if (last != null && (last.columns != frame.columns || last.rows != frame.rows)) {
            note(last)
            note(frame)
        }
    }

    /** The sheet is gone, and [frame] is the last picture that came under it: only what comes from now on is said. */
    fun uncovered(frame: TerminalFrame) {
        if (unheard == null) return
        unheard(frame)
        note(frame)
        unheard = null
    }

    /** That output came under a sheet, once for all of it. */
    fun missed(): Said? = Said.Missed.takeIf { missed }.also { missed = false }

    /** What this said last never got its words, as a sheet opened: it counts as what came under the sheet. */
    fun unsaid() {
        missed = true
    }

    private fun note(frame: TerminalFrame) {
        arrived()
        mark = mark?.atHeightOf(frame)
        if (rested(frame) != null) missed = true
    }

    /**
     * The same line in a [frame] of another height, which the keyboard of the sheet makes, maybe in one picture with output.
     * A taller terminal takes lines back from the scrollback, and that moves the count of all lines. What stands on the line
     * now is taken as known: a shell draws its prompt anew for the new size.
     */
    private fun Mark.atHeightOf(frame: TerminalFrame): Mark {
        if (columns != frame.columns || rows == frame.rows || frame.alternateScreen || frame.scrolledBack > 0) return this
        val moved = line + frame.firstKept - firstKept
        return Mark(moved, spoken(frame, (moved - frame.scrolledOff).toInt()), columns, frame.rows, frame.firstKept)
    }

    /** The oldest line of the scrollback, counted as [Mark.line] is. */
    private val TerminalFrame.firstKept: Long get() = scrolledOff - scrollback

    /** Another screen than before: said once, and what stood on the shell's meanwhile is not new. */
    private fun changedScreen(frame: TerminalFrame): Said? {
        if (frame.alternateScreen == fullScreen) return null
        fullScreen = frame.alternateScreen
        if (fullScreen) return Said.FullScreen
        mark = markOf(frame)
        return Said.BackAtShell
    }

    private fun markOf(frame: TerminalFrame) =
        Mark(frame.scrolledOff + frame.cursorRow, spoken(frame, frame.cursorRow), frame.columns, frame.rows, frame.firstKept)

    /** The newest of [lines] that fit; [more] came before them and left the screen. */
    private fun said(more: Int, lines: List<String>): Said.Lines {
        var room = maxCharacters
        val last = ArrayDeque<String>()
        for (line in lines.takeLast(maxLines).asReversed()) {
            if (room <= 1) break
            val fits = if (line.length <= room) line else line.take(room - 1) + "…"
            last.addFirst(fits)
            room -= fits.length
        }
        return Said.Lines(more + lines.size, last)
    }

    private fun spoken(frame: TerminalFrame, row: Int): String = frame.lines.getOrNull(row)?.let { spokenLine(it.text) }.orEmpty()
}

/**
 * A line a program printed, for a screen reader: without the characters that control, hide or turn the text, which the
 * surface does not show either, and with the runs of blanks that line up a table as one.
 */
internal fun spokenLine(text: String): String = UntrustedString.of(text, maxLength = text.length.coerceAtLeast(1)).segments
    .filterIsInstance<UntrustedString.Segment.Plain>()
    .joinToString("") { it.text }
    .replace(BLANKS, " ")
    .trim()

private val BLANKS = Regex("\\s{2,}")
