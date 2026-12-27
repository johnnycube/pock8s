package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecConnection
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * An open [DemoShell]. It ends like a real one: with `exit`, with [close], with the [scope][CoroutineScope] it was opened in, with
 * the cluster's session, and when its container is there no more ([ending]).
 */
internal class DemoShellConnection(pod: String, size: TerminalSize, scope: CoroutineScope, ending: Flow<Ending?>) : ExecConnection {
    /** What ends a shell that the user did not end. */
    enum class Ending { SESSION_CLOSED, KILLED }

    private val out = Channel<ByteArray>(Channel.UNLIMITED)
    private val end = CompletableDeferred<ExecEnd>()
    private val life = Job(scope.coroutineContext[Job])
    private val typing = Mutex()
    private val shell = DemoShell(pod, size, print = { out.trySend(it.encodeToByteArray()) }, exit = { finish(ExecEnd.Exited(it)) })

    init {
        life.invokeOnCompletion { finish(ExecEnd.Closed(ExecCloseReason.USER)) }
        (scope + life).launch {
            when (ending.filterNotNull().first()) {
                Ending.SESSION_CLOSED -> finish(ExecEnd.Closed(ExecCloseReason.SESSION_CLOSED))
                Ending.KILLED -> finish(ExecEnd.Exited(KILLED_CODE))
            }
        }
    }

    override val output: Flow<ByteArray> = out.receiveAsFlow()

    override suspend fun write(bytes: ByteArray) = typing.withLock { if (!end.isCompleted) shell.receive(bytes) }

    override suspend fun resize(size: TerminalSize) = typing.withLock { if (!end.isCompleted) shell.resize(size) }

    override suspend fun awaitEnd(): ExecEnd = end.await()

    override fun close() = finish(ExecEnd.Closed(ExecCloseReason.USER))

    /** Settles the end once. What was printed before it still arrives. */
    private fun finish(how: ExecEnd) {
        if (!end.complete(how)) return
        out.close()
        life.cancel()
    }

    private companion object {
        /** What a container runtime reports of a process it killed: 128 and signal 9. */
        const val KILLED_CODE = 137
    }
}

/**
 * A scripted shell: a prompt with line editing (echo, Backspace, Ctrl-C, Ctrl-D), a few commands, and a small `vi` on the alternate
 * screen, which is enough to try the terminal and its keys. It runs nothing: a line is compared with the words of [run] and
 * answered with text through [print].
 *
 * What `vi` saves lasts as long as the shell.
 */
internal class DemoShell(
    private val pod: String,
    private var size: TerminalSize,
    private val print: (String) -> Unit,
    private val exit: (Int) -> Unit,
) {
    private val files = mutableMapOf<String, String>()
    private val line = StringBuilder()
    private var pending = ByteArray(0)
    private var editor: Editor? = null

    private class Editor(val file: String) {
        val text = StringBuilder()
        var insert = false
        var command: StringBuilder? = null
    }

    init {
        print("demo shell: nothing runs here, try help\r\n$PROMPT")
    }

    fun resize(size: TerminalSize) {
        this.size = size
        editor?.let(::draw)
    }

    fun receive(bytes: ByteArray) {
        val data = pending + bytes
        pending = ByteArray(0)
        var index = 0
        while (index < data.size) {
            val isEscape = data[index].toInt() == ESC
            val length = if (isEscape) escapeAt(data, index) else utf8At(data, index)
            // The rest of a key or a character comes with the next bytes.
            if (index + length > data.size) {
                pending = data.copyOfRange(index, data.size)
                return
            }
            when {
                !isEscape -> typed(data.copyOfRange(index, index + length).decodeToString())
                length == 1 -> escaped()
            }
            index += length
        }
    }

    /** The length of the escape sequence at [at], one more than there is when it is cut off. A lone ESC is the key. */
    private fun escapeAt(data: ByteArray, at: Int): Int {
        val next = data.getOrNull(at + 1)?.toInt()?.toChar()
        if (next != '[' && next != 'O') return 1
        var end = at + 2
        while (end < data.size && data[end].toInt().toChar() !in '@'..'~') end++
        return end + 1 - at
    }

    /** The length of the UTF-8 character at [at], from its first byte. */
    private fun utf8At(data: ByteArray, at: Int): Int {
        val first = data[at].toInt() and 0xFF
        return when {
            first >= 0xF0 -> 4
            first >= 0xE0 -> 3
            first >= 0xC0 -> 2
            else -> 1
        }
    }

    private fun escaped() {
        val vi = editor ?: return
        vi.insert = false
        vi.command = null
        draw(vi)
    }

    private fun typed(text: String) {
        editor?.let { return edited(it, text) }
        when (text) {
            "\r", "\n" -> {
                print("\r\n")
                val command = line.toString()
                line.clear()
                run(command)
            }
            in BACKSPACE -> if (line.isNotEmpty()) {
                line.dropLastCharacter()
                print("\b \b")
            }
            "\u0003" -> {
                line.clear()
                print("^C\r\n$PROMPT")
            }
            "\u0004" -> if (line.isEmpty()) exit(0)
            "\t" -> Unit
            else -> {
                line.append(text)
                print(text)
            }
        }
    }

    private fun run(command: String) {
        val words = command.split(' ').filter { it.isNotEmpty() }
        val rest = words.drop(1)
        when (words.firstOrNull()) {
            null -> Unit
            "help" -> print("$COMMANDS\r\n")
            "hostname" -> print("$pod\r\n")
            "echo" -> print(rest.joinToString(" ") + "\r\n")
            "printf" -> print(rest.joinToString(" "))
            "stty" -> print("${size.rows} ${size.columns}\r\n")
            "colors" -> print("\u001b[31mred\u001b[0m \u001b[32mgreen\u001b[0m \u001b[1mbold\u001b[0m\r\n")
            "seq" -> print((1..(rest.firstOrNull()?.toIntOrNull() ?: 0).coerceAtMost(MOST_LINES)).joinToString("") { "$it\r\n" })
            "vi" -> return edit(rest.firstOrNull() ?: "untitled")
            "exit" -> return exit(rest.firstOrNull()?.toIntOrNull() ?: 0)
            else -> print("sh: ${words.first()}: not found\r\n")
        }
        print(PROMPT)
    }

    private fun edit(file: String) {
        val vi = Editor(file)
        files[file]?.let(vi.text::append)
        editor = vi
        // Alternate screen and application cursor keys, as vim asks for them.
        print("\u001b[?1049h\u001b[?1h")
        draw(vi)
    }

    private fun edited(vi: Editor, text: String) {
        val command = vi.command
        when {
            command != null -> if (text == "\r" || text == "\n") return commanded(vi, command.toString()) else command.typed(text)
            vi.insert -> if (text == "\r" || text == "\n") vi.text.append('\n') else vi.text.typed(text)
            text == "i" -> vi.insert = true
            text == ":" -> vi.command = StringBuilder()
            else -> return
        }
        draw(vi)
    }

    private fun commanded(vi: Editor, command: String) {
        vi.command = null
        if (command in SAVES) files[vi.file] = vi.text.toString()
        if (command !in LEAVES) return draw(vi)
        editor = null
        print("\u001b[?1l\u001b[?1049l$PROMPT")
    }

    private fun StringBuilder.typed(text: String) {
        if (text in BACKSPACE) dropLastCharacter() else append(text)
    }

    /** A character outside the first 65,536, an emoji for one, takes two places. */
    private fun StringBuilder.dropLastCharacter() {
        val pair = length > 1 && this[length - 1].isLowSurrogate() && this[length - 2].isHighSurrogate()
        setLength((length - if (pair) 2 else 1).coerceAtLeast(0))
    }

    /** Draws the whole editor: the text, `~` for the empty rows, and the status line at the bottom. */
    private fun draw(vi: Editor) {
        val rows = (size.rows - 1).coerceIn(1, MOST_LINES)
        val lines = vi.text.split("\n")
        // The end of the text, where the cursor is, stays on the screen.
        val shown = lines.takeLast(rows)
        val status = when {
            vi.command != null -> ":${vi.command}"
            vi.insert -> "-- INSERT --"
            else -> "\"${vi.file}\""
        }
        print(
            buildString {
                append("\u001b[H\u001b[2J")
                for (row in 1..rows) append("\u001b[$row;1H").append(shown.getOrNull(row - 1) ?: "~")
                append("\u001b[${rows + 1};1H").append(status)
                if (vi.command == null) append("\u001b[${shown.size};${shown.last().length + 1}H")
            },
        )
    }

    private companion object {
        const val ESC = 0x1B
        const val PROMPT = "$ "
        const val COMMANDS = "help, hostname, echo, printf, stty size, colors, seq <n>, vi <file>, exit [code]"

        /** What `seq` prints at most, so a typing mistake does not fill the memory. */
        const val MOST_LINES = 10_000
        val BACKSPACE = setOf("\u007f", "\b")
        val SAVES = setOf("w", "wq", "x")
        val LEAVES = setOf("wq", "x", "q", "q!")
    }
}
