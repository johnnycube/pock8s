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
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * An open [DemoShell]. It ends like a real one: with `exit`, with [close], with the [scope][CoroutineScope] it was opened in, with
 * the cluster's session, and when its container is there no more ([ending]).
 */
internal class DemoShellConnection(
    pod: String,
    size: TerminalSize,
    now: () -> Instant,
    scope: CoroutineScope,
    ending: Flow<Ending?>,
) : ExecConnection {
    /** What ends a shell that the user did not end. */
    enum class Ending { SESSION_CLOSED, KILLED }

    private val out = Channel<ByteArray>(Channel.UNLIMITED)
    private val end = CompletableDeferred<ExecEnd>()
    private val life = Job(scope.coroutineContext[Job])
    private val typing = Mutex()
    private val shell = DemoShell(pod, size, now, print = { out.trySend(it.encodeToByteArray()) }, exit = { finish(ExecEnd.Exited(it)) })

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
 * [answer], and answered with text through [print].
 *
 * What `vi` saves lasts as long as the shell.
 */
internal class DemoShell(
    private val pod: String,
    private var size: TerminalSize,
    private val now: () -> Instant,
    private val print: (String) -> Unit,
    private val exit: (Int) -> Unit,
) {
    private val files = FILES.toMutableMap()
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
            "printf" -> print(rest.joinToString(" "))
            "stty" -> print("${size.rows} ${size.columns}\r\n")
            "colors" -> print("\u001b[31mred\u001b[0m \u001b[32mgreen\u001b[0m \u001b[1mbold\u001b[0m\r\n")
            "seq" -> print((1..(rest.firstOrNull()?.toIntOrNull() ?: 0).coerceAtMost(MOST_LINES)).joinToString("") { "$it\r\n" })
            "vi" -> return edit(rest.firstOrNull() ?: "untitled")
            "exit" -> return exit(rest.firstOrNull()?.toIntOrNull() ?: 0)
            else -> print(answer(words.first(), rest).lines().joinToString("") { "$it\r\n" })
        }
        print(PROMPT)
    }

    /** What a command prints that only looks something up, without the last line break. */
    private fun answer(command: String, rest: List<String>): String = when (command) {
        "help" -> COMMANDS
        "hostname" -> pod
        "echo" -> rest.joinToString(" ")
        "pwd" -> HOME
        "whoami" -> USER
        "id" -> "uid=1000($USER) gid=1000($USER) groups=1000($USER)"
        "env" -> environment()
        "ps" -> PROCESSES
        "df" -> DISKS
        "date" -> date(now())
        "uname" -> if ("-a" in rest) "Linux $pod $KERNEL aarch64 Linux" else "Linux"
        "ls" -> list(rest.firstOrNull { !it.startsWith("-") } ?: HOME)
        "cat" -> if (rest.isEmpty()) "cat: name a file, ls shows some" else rest.joinToString("\n") { read(it) }
        else -> "sh: $command: not in the demo shell, try help"
    }

    private fun environment() = listOf(
        "HOME=$HOME",
        "HOSTNAME=$pod",
        "KUBERNETES_SERVICE_HOST=${DemoWorld.API_SERVER}",
        "KUBERNETES_SERVICE_PORT=443",
        "PATH=/usr/local/bin:/usr/bin:/bin",
        "PWD=$HOME",
        "USER=$USER",
    ).joinToString("\n")

    /** As `date` writes it: `Mon Dec 28 09:05:00 UTC 2026`. */
    private fun date(at: Instant): String {
        val (day, time) = at.wholeSeconds().toString().removeSuffix("Z").split('T')
        val (year, month, inMonth) = day.split('-')
        val weekday = WEEKDAYS[((at.epochSeconds / 1.days.inWholeSeconds) % WEEKDAYS.size).toInt()]
        return "$weekday ${MONTHS[month.toInt() - 1]} ${inMonth.trimStart('0').padStart(2)} $time UTC $year"
    }

    /** The name [files] has for [path]; what lies in [HOME] is there without its folder. */
    private fun nameOf(path: String): String = path.removePrefix("./").removePrefix("$HOME/")

    private fun read(path: String): String = files[nameOf(path)]?.removeSuffix("\n") ?: "cat: $path: No such file or directory"

    private fun list(path: String): String {
        val folder = path.trimEnd('/').let { if (it == ".") HOME else it }
        val inside = files.keys.filter { if (folder == HOME) '/' !in it else it.substringBeforeLast('/', HOME) == folder }
        return when {
            nameOf(path) in files -> path
            folder.isEmpty() -> FOLDERS.joinToString("  ")
            inside.isNotEmpty() || folder.removePrefix("/") in FOLDERS ->
                inside.map { it.substringAfterLast('/') }.sorted().joinToString("  ")
            else -> "ls: $path: No such file or directory"
        }
    }

    private fun edit(file: String) {
        val vi = Editor(file)
        files[nameOf(file)]?.let(vi.text::append)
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
        if (command in SAVES) files[nameOf(vi.file)] = vi.text.toString()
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
        const val COMMANDS = "help, ls [folder], cat <file>, vi <file>, pwd, whoami, id, env, ps, df, date, uname [-a],\n" +
            "hostname, echo, printf, stty size, colors, seq <n>, exit [code]"
        const val HOME = "/app"
        const val USER = "demo"
        const val KERNEL = "6.12.0-demo"
        const val PROCESSES = "PID   USER     TIME  COMMAND\n" +
            "    1 $USER      0:07 $HOME/server\n" +
            "   23 $USER      0:00 sh\n" +
            "   24 $USER      0:00 ps"
        const val DISKS = "Filesystem      Size  Used Avail Use% Mounted on\n" +
            "overlay          40G   12G   28G  30% /\n" +
            "tmpfs            64M     0   64M   0% /dev"
        val FOLDERS = listOf("app", "bin", "dev", "etc", "home", "proc", "tmp", "usr", "var")

        /** What is there before `vi` saves something. */
        val FILES = mapOf(
            "readme.txt" to "This shell is a script inside pock8s. No container runs it, and nothing you type is executed.\n" +
                "Try help, or vi notes.txt to write a file.\n",
            "/etc/os-release" to "NAME=\"Demo Linux\"\nID=demo\n",
        )

        /** 1 January 1970 was a Thursday. */
        val WEEKDAYS = listOf("Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed")
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

        /** What `seq` prints at most, so a typing mistake does not fill the memory. */
        const val MOST_LINES = 10_000
        val BACKSPACE = setOf("\u007f", "\b")
        val SAVES = setOf("w", "wq", "x")
        val LEAVES = setOf("wq", "x", "q", "q!")
    }
}
