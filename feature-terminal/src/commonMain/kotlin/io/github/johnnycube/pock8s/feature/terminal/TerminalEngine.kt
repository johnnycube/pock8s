package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.terminal.CursorShape
import io.github.johnnycube.pock8s.terminal.InputModes
import io.github.johnnycube.pock8s.terminal.Terminal
import io.github.johnnycube.pock8s.terminal.TerminalHost
import io.github.johnnycube.pock8s.terminal.TerminalLimits
import io.github.johnnycube.pock8s.terminal.TerminalLine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * The terminal core of one session, as decision 0004 asks the UI to run it: the core is not thread safe, so it lives on
 * one thread of its own ([confined]) and nothing else touches it; output is written in chunks of at most [CHUNK_BYTES]
 * with the thread given up between them, so a flood from the pod never blocks the app; after each chunk an immutable
 * [TerminalFrame] of the lines in view is published for the renderer, which draws at frame rate from the newest one.
 *
 * Nothing here slows the pod: the WebSocket is read as fast as the network delivers, and what [feed] has not taken yet
 * waits in kube-kmp, up to 16 MiB. A shell that prints faster than this for long enough to fill that is ended by
 * kube-kmp (`STREAM_BACKLOG`), and the screen says so (`ExecFailure.OutputTooFast`).
 *
 * Everything the pod prints is untrusted. It reaches the screen only as cells of [TerminalFrame], drawn inside the
 * terminal surface. The core keeps no title, follows no link and refuses clipboard writes (OSC 52), which it counts in
 * [clipboardRefusals] so the screen can say so once per session. Its answers to queries (device attributes, cursor
 * position) go to [reports], a queue of [REPORT_QUEUE] that drops reports when the session does not take them, so a pod
 * that never reads cannot make the app hold them without end. The session takes one only when it can send it. Each report
 * has a number, so the session can keep it in order with what the user types ([reported]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalEngine(
    columns: Int = 80,
    rows: Int = 24,
    private val confined: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    private val replies = Channel<TerminalReport>(REPORT_QUEUE)
    private val refused = MutableStateFlow(0)

    private val terminal = Terminal(
        columns,
        rows,
        host = object : TerminalHost {
            override fun reply(bytes: ByteArray) {
                // Full: this report is dropped, and gets no number.
                val number = reported + 1
                if (replies.trySend(TerminalReport(number, bytes)).isSuccess) reported = number
            }

            override fun clipboardWriteRefused() {
                refused.value++
            }
        },
    )

    /** Lines scrolled back from the bottom; 0 follows the output. Touched on [confined] only. */
    private var scrolledBack = 0

    private val frames = MutableStateFlow(snapshot())

    /** The newest picture of the lines in view. */
    val frame: StateFlow<TerminalFrame> = frames.asStateFlow()

    /** How often the program asked to set the clipboard and the core refused. */
    val clipboardRefusals: StateFlow<Int> = refused.asStateFlow()

    /** The core's answers to the program's queries, for the session's input. */
    val reports: ReceiveChannel<TerminalReport> = replies

    /** The number of the newest report queued: input typed now belongs after it. Written on [confined] only. */
    @Volatile
    var reported: Long = 0
        private set

    /** Writes the program's output, a chunk at a time, and publishes a frame after each chunk. */
    suspend fun feed(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            val length = minOf(CHUNK_BYTES, bytes.size - offset)
            val from = offset
            withContext(confined) {
                val before = terminal.scrolledOffLines
                terminal.write(bytes, from, length)
                // New output while scrolled back keeps the same lines in view, until the full scrollback drops them.
                if (scrolledBack > 0) {
                    val new = (terminal.scrolledOffLines - before).coerceAtMost(TerminalLimits.MAX_SCROLLBACK_CELLS.toLong()).toInt()
                    scrolledBack = (scrolledBack + new).coerceAtMost(terminal.scrollbackSize)
                }
                publish()
            }
            offset += length
        }
    }

    /** Sets the size the view measured. The main screen reflows; the program learns it from the session's resize. */
    suspend fun resize(columns: Int, rows: Int) = withContext(confined) {
        terminal.resize(columns.coerceIn(1, TerminalLimits.MAX_COLUMNS), rows.coerceIn(1, TerminalLimits.MAX_ROWS))
        scrolledBack = scrolledBack.coerceIn(0, terminal.scrollbackSize)
        publish()
    }

    /** Scrolls the view [lines] into the scrollback (positive) or back towards the output (negative). */
    suspend fun scrollBy(lines: Int) = withContext(confined) {
        val next = (scrolledBack + lines).coerceIn(0, terminal.scrollbackSize)
        if (next != scrolledBack) {
            scrolledBack = next
            publish()
        }
    }

    /** Scrolls by [pages] of the height in view less one line, which stays as the point to read on from. */
    suspend fun scrollPages(pages: Int) = scrollBy(pages * (frames.value.rows - 1).coerceAtLeast(1))

    suspend fun scrollToBottom() = scrollBy(-Int.MAX_VALUE / 2)

    /**
     * A new shell on the same screen: modes and the screen start over (RIS). What the last shell left on the main screen
     * is scrolled into the scrollback first, so it can still be read there.
     */
    suspend fun reset() = withContext(confined) {
        terminal.write(LEAVE_ALTERNATE_SCREEN)
        if ((0 until terminal.rows).any { terminal.line(it).toText().isNotEmpty() }) {
            terminal.write("\r\n".repeat(terminal.rows))
        }
        terminal.reset()
        scrolledBack = 0
        // Answers to the old shell's queries mean nothing to the new one.
        do {
            val drained = replies.tryReceive().isSuccess
        } while (drained)
        publish()
    }

    /** The modes the key encoder needs for the next key. */
    suspend fun inputModes(): InputModes = withContext(confined) { terminal.inputModes }

    private fun publish() {
        frames.value = snapshot()
    }

    private fun snapshot(): TerminalFrame {
        val top = -scrolledBack
        val lines = List(terminal.rows) { index ->
            val line = terminal.line(top + index)
            val codes = IntArray(line.columns) { line.codePoint(it) }
            val styles = LongArray(line.columns) { line.style(it).bits }
            var marked: Map<Int, String>? = null
            for (column in 0 until line.columns) {
                if (line.combiningMarks(column) != null) {
                    marked = (marked ?: emptyMap()) + (column to line.text(column))
                }
            }
            FrameLine(codes, styles, marked.orEmpty(), line.toText(), line.goesOn())
        }
        var above = 0
        while (top - above > -terminal.scrollbackSize && terminal.line(top - above - 1).goesOn()) above++
        return TerminalFrame(
            columns = terminal.columns,
            rows = terminal.rows,
            lines = lines,
            cursorRow = terminal.cursorRow + scrolledBack,
            cursorColumn = terminal.cursorColumn,
            cursorVisible = terminal.isCursorVisible && scrolledBack == 0,
            cursorShape = terminal.cursorShape,
            reverseVideo = terminal.isReverseVideo,
            alternateScreen = terminal.isAlternateScreen,
            scrolledBack = scrolledBack,
            scrollback = terminal.scrollbackSize,
            generation = terminal.generation,
            scrolledOff = terminal.scrolledOffLines,
            startsAbove = above,
        )
    }

    /** The terminal wrapped the line, or it is full: the `sh` of BusyBox feeds a line itself where one that is typed is full. */
    private fun TerminalLine.goesOn(): Boolean =
        isWrapped || codePoint(columns - 1) != 0 || style(columns - 1).isWideContinuation

    companion object {
        /** Decision 0004 asks for chunks of 16 to 64 KB; the smaller end keeps a frame within reach of every write. */
        const val CHUNK_BYTES: Int = 16 * 1024

        private const val LEAVE_ALTERNATE_SCREEN = "\u001b[?1049l\u001b[0m"

        /** Reports waiting for the session; more are dropped. */
        const val REPORT_QUEUE: Int = 16
    }
}

/** One answer to a query of the program; [number] counts those queued, from 1. */
class TerminalReport(val number: Long, val bytes: ByteArray)

/**
 * One line in view: code points and packed styles per cell, the cells with combining marks as text, and the plain text.
 * [goesOn] when what stands on it may go on in the next one, as it reaches the edge.
 */
@Immutable
class FrameLine(val codes: IntArray, val styles: LongArray, val marked: Map<Int, String>, val text: String, val goesOn: Boolean)

/** What the renderer draws: an immutable copy of the lines in view and the cursor, made on the terminal's thread. */
@Immutable
class TerminalFrame(
    val columns: Int,
    val rows: Int,
    val lines: List<FrameLine>,
    /** The cursor's row in view; outside 0 until [rows] when scrolled away. */
    val cursorRow: Int,
    val cursorColumn: Int,
    val cursorVisible: Boolean,
    val cursorShape: CursorShape,
    val reverseVideo: Boolean,
    val alternateScreen: Boolean,
    /** Lines scrolled back from the bottom; 0 follows the output. */
    val scrolledBack: Int,
    /** Lines in the scrollback of the screen in view. */
    val scrollback: Int,
    val generation: Long,
    /** Lines that left the top of the shell's screen so far: with [cursorRow] it says which lines are new. */
    val scrolledOff: Long,
    /** How many lines above the first one in view its text began ([FrameLine.goesOn]); 0 when it begins there. */
    val startsAbove: Int,
) {
    /** The lines in view as text, for copy and for a screen reader. */
    val text: String get() = lines.joinToString("\n") { it.text }.trimEnd('\n')

    companion object {
        /** A blank screen before the view measured itself. */
        fun blank(columns: Int = 80, rows: Int = 24): TerminalFrame = TerminalFrame(
            columns, rows, List(rows) { FrameLine(IntArray(columns), LongArray(columns), emptyMap(), "", false) },
            0, 0, false, CursorShape.Block, false, false, 0, 0, 0, 0, 0,
        )
    }
}
