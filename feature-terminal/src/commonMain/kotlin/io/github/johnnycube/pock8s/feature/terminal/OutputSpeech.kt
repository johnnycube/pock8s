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
}

/**
 * Decides what a screen reader hears of the program's output, from the pictures of the terminal in which it rested. The
 * rows after the one the cursor was on the last time are new, up to the cursor's row now. That row itself is new too when
 * its text changed, such as a question that waits for its answer, unless the user typed on it: the reader's own keyboard
 * echo said that. Nor are the rows new in which what was typed there goes on, as a long command does on a narrow screen.
 *
 * At most [maxLines] lines and [maxCharacters] characters, the newest. Nothing of a full-screen program, whose screen is
 * read line by line, and nothing while the user has scrolled back. A first picture, another size and a cleared screen
 * start over without a word. What it answers is output of the pod: it is cleaned here, and the app's word goes first.
 */
internal class OutputSpeech(private val maxLines: Int = 4, private val maxCharacters: Int = 300) {
    /** Where the cursor was when something was last looked at: its line counted from the start, and what stood on it. */
    private class Mark(val line: Long, val text: String, val columns: Int, val rows: Int)

    private var mark: Mark? = null
    private var fullScreen = false

    /** Keys the user typed, those of them typed before the newest picture came, and those whose line the cursor has left. */
    private var typed = 0L
    private var typedBefore = 0L
    private var typedAndLeft = 0L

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

    /** Another screen than before: said once, and what stood on the shell's meanwhile is not new. */
    private fun changedScreen(frame: TerminalFrame): Said? {
        if (frame.alternateScreen == fullScreen) return null
        fullScreen = frame.alternateScreen
        if (fullScreen) return Said.FullScreen
        mark = markOf(frame)
        return Said.BackAtShell
    }

    private fun markOf(frame: TerminalFrame) =
        Mark(frame.scrolledOff + frame.cursorRow, spoken(frame, frame.cursorRow), frame.columns, frame.rows)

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
