package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.TerminalSize

/**
 * A scripted shell on a [FakeExecProcess], enough to drive a terminal as a person would: a prompt with line editing
 * (echo, Backspace, Ctrl-C), a few commands, and a small `vi` on the alternate screen with application cursor keys,
 * insert mode and `:wq`. It answers on the process's input hook, so a test types and then reads the terminal.
 *
 * Commands: `echo <text>`, `stty size` (the rows and columns the terminal last sent), `printf <text>` (no newline),
 * `colors` (a line of red, green and bold), `seq <n>` (lines 1 to n, for the scrollback), `vi <file>`, `exit [code]`.
 * Anything else is "not found". [files] holds what `vi` saved; [keys] what the shell saw that a line does not show:
 * `UP`, `DOWN`, `LEFT`, `RIGHT` (with `APP-` when they came as application keys), `TAB`, `ESC`, `CTRL-C`, `CTRL-D`.
 */
class FakeShell(private val process: FakeExecProcess, private val prompt: String = "$ ") {
    val files: MutableMap<String, String> = mutableMapOf()
    val keys: MutableList<String> = mutableListOf()

    private val line = StringBuilder()
    private var size: TerminalSize = process.resizes.value.last()
    private var pending = ByteArray(0)
    private var editor: Editor? = null

    private class Editor(val file: String) {
        val text = StringBuilder()
        var insert = false
        var command: StringBuilder? = null
    }

    init {
        process.onInput = { bytes -> receive(bytes) }
        process.onResize = { size = it }
        process.print(prompt)
    }

    private fun receive(bytes: ByteArray) {
        val data = pending + bytes
        pending = ByteArray(0)
        var index = 0
        while (index < data.size) {
            val byte = data[index].toInt() and 0xFF
            if (byte == ESC) {
                val sequence = escape(data, index)
                if (sequence == null) {
                    pending = data.copyOfRange(index, data.size)
                    return
                }
                key(sequence.first)
                index += sequence.second
                continue
            }
            val text = utf8At(data, index)
            if (text == null) {
                pending = data.copyOfRange(index, data.size)
                return
            }
            char(text.first)
            index += text.second
        }
    }

    /** The key an escape sequence stands for, and its length; null when it is cut off. A lone ESC is ESC. */
    private fun escape(data: ByteArray, at: Int): Pair<String, Int>? {
        if (at + 1 >= data.size) return "ESC" to 1
        val next = data[at + 1].toInt().toChar()
        if (next != '[' && next != 'O') return "ESC" to 1
        if (at + 2 >= data.size) return null
        val prefix = if (next == 'O') "APP-" else ""
        // Bracketed paste markers and other CSI sequences end at their final byte.
        var end = at + 2
        while (end < data.size && data[end].toInt().toChar() !in '@'..'~') end++
        if (end >= data.size) return null
        val body = data.copyOfRange(at + 2, end + 1).decodeToString()
        val name = when (body.last()) {
            'A' -> "UP"
            'B' -> "DOWN"
            'C' -> "RIGHT"
            'D' -> "LEFT"
            'H' -> "HOME"
            'F' -> "END"
            '~' -> when (body) {
                "5~" -> "PGUP"
                "6~" -> "PGDN"
                "200~" -> "PASTE-START"
                "201~" -> "PASTE-END"
                else -> "CSI-$body"
            }
            else -> "CSI-$body"
        }
        return prefix + name to end + 1 - at
    }

    private fun key(name: String) {
        keys += name
        val vi = editor ?: return
        if (name == "ESC") {
            vi.insert = false
            vi.command = null
            drawEditor(vi)
        }
    }

    private fun char(text: String) {
        editor?.let { return editorChar(it, text) }
        when (text) {
            "\r", "\n" -> {
                process.print("\r\n")
                run(line.toString().trim())
                line.clear()
            }
            "\u007f", "\b" -> if (line.isNotEmpty()) {
                line.deleteAt(line.length - 1)
                process.print("\b \b")
            }
            "\u0003" -> {
                keys += "CTRL-C"
                line.clear()
                process.print("^C\r\n$prompt")
            }
            "\u0004" -> {
                keys += "CTRL-D"
                if (line.isEmpty()) process.exit(0)
            }
            "\t" -> keys += "TAB"
            else -> {
                line.append(text)
                process.print(text)
            }
        }
    }

    private fun run(command: String) {
        val words = command.split(' ').filter { it.isNotEmpty() }
        when (words.firstOrNull()) {
            null -> Unit
            "echo" -> process.print(words.drop(1).joinToString(" ") + "\r\n")
            "printf" -> process.print(words.drop(1).joinToString(" "))
            "stty" -> process.print("${size.rows} ${size.columns}\r\n")
            "colors" -> process.print("\u001b[31mred\u001b[0m \u001b[32mgreen\u001b[0m \u001b[1mbold\u001b[0m\r\n")
            "seq" -> (1..(words.getOrNull(1)?.toIntOrNull() ?: 0)).forEach { process.print("$it\r\n") }
            "vi" -> {
                val vi = Editor(words.getOrNull(1) ?: "untitled")
                files[vi.file]?.let { vi.text.append(it) }
                editor = vi
                // Alternate screen and application cursor keys, as vim asks for them.
                process.print("\u001b[?1049h\u001b[?1h")
                drawEditor(vi)
                return
            }
            "exit" -> {
                process.exit(words.getOrNull(1)?.toIntOrNull() ?: 0)
                return
            }
            else -> process.print("sh: ${words.first()}: not found\r\n")
        }
        process.print(prompt)
    }

    private fun editorChar(vi: Editor, text: String) {
        val command = vi.command
        when {
            command != null -> when (text) {
                "\r", "\n" -> {
                    vi.command = null
                    if (command.toString() in setOf("wq", "x", "w")) files[vi.file] = vi.text.toString()
                    if (command.toString() in setOf("wq", "x", "q", "q!")) return leaveEditor() else drawEditor(vi)
                }
                else -> {
                    command.append(text)
                    drawEditor(vi)
                }
            }
            vi.insert -> when (text) {
                "\u007f", "\b" -> if (vi.text.isNotEmpty()) vi.text.deleteAt(vi.text.length - 1).also { drawEditor(vi) }
                "\r", "\n" -> vi.text.append('\n').also { drawEditor(vi) }
                else -> vi.text.append(text).also { drawEditor(vi) }
            }
            text == "i" -> {
                vi.insert = true
                drawEditor(vi)
            }
            text == ":" -> {
                vi.command = StringBuilder()
                drawEditor(vi)
            }
        }
    }

    private fun leaveEditor() {
        editor = null
        process.print("\u001b[?1l\u001b[?1049l")
        process.print(prompt)
    }

    /** Redraws the whole editor: the text, `~` for the empty rows, and the status line at the bottom. */
    private fun drawEditor(vi: Editor) {
        val out = StringBuilder("\u001b[H\u001b[2J")
        val lines = vi.text.toString().split('\n')
        for (row in 0 until size.rows - 1) {
            out.append("\u001b[${row + 1};1H")
            out.append(lines.getOrNull(row) ?: "~")
        }
        out.append("\u001b[${size.rows};1H")
        val status = when {
            vi.command != null -> ":${vi.command}"
            vi.insert -> "-- INSERT --"
            else -> "\"${vi.file}\""
        }
        out.append(status)
        val cursorRow = lines.size
        val cursorColumn = lines.last().length + 1
        if (vi.command == null) out.append("\u001b[$cursorRow;${cursorColumn}H")
        process.print(out.toString())
    }

    /** The UTF-8 character at [at] and its length; null when it is cut off. */
    private fun utf8At(data: ByteArray, at: Int): Pair<String, Int>? {
        val first = data[at].toInt() and 0xFF
        val length = when {
            first < 0x80 -> 1
            first >= 0xF0 -> 4
            first >= 0xE0 -> 3
            first >= 0xC0 -> 2
            else -> 1
        }
        if (at + length > data.size) return null
        return data.copyOfRange(at, at + length).decodeToString() to length
    }

    private companion object {
        const val ESC = 0x1B
    }
}
