package io.github.johnnycube.pock8s.feature.logs

import kotlin.time.Instant

/**
 * Text helpers of the log viewer. Times are UTC, as the container runtime stamps them: the app has no time zone
 * library, and a log compared with another tool or a colleague's paste reads the same.
 */
internal object LogFormat {
    private const val SECONDS_PER_DAY = 86_400L
    private const val NANOS_PER_MILLI = 1_000_000

    /** `HH:mm:ss.SSSZ` in UTC, for the time column. */
    fun clock(instant: Instant): String {
        val second = instant.epochSeconds.mod(SECONDS_PER_DAY)
        val millis = instant.nanosecondsOfSecond / NANOS_PER_MILLI
        return "${pad(second / 3_600)}:${pad(second % 3_600 / 60)}:${pad(second % 60)}.${millis.toString().padStart(3, '0')}Z"
    }

    private fun pad(value: Long): String = value.toString().padStart(2, '0')

    /**
     * The lines of [rows] as plain text for the clipboard, one per line: the source when there are several, the
     * timestamp when the user shows them. Markers are the app's words, not the log's, and stay out.
     */
    fun copy(rows: List<LogRow>, sources: Boolean, timestamps: Boolean): String = rows
        .filterIsInstance<LogRow.Line>()
        .joinToString("\n") { row -> line(row, sources, timestamps) }

    fun line(row: LogRow.Line, sources: Boolean, timestamps: Boolean): String = buildString {
        if (sources) append(row.line.source.label).append(' ')
        if (timestamps) row.line.timestamp?.let { append(it.toString()).append(' ') }
        append(row.line.text)
    }
}

/**
 * Pretty-prints a log line that is one JSON object or array, for the line sheet. A small reader instead of a JSON
 * library: the feature needs no parsing beyond this view, and the result only re-indents the line. Strings and numbers
 * are copied as they were written, escapes included. Anything that is not valid JSON, or nests deeper than [MAX_DEPTH],
 * gives null and the sheet shows the plain line.
 */
internal object JsonPretty {
    private const val MAX_DEPTH = 64
    private const val INDENT = "  "

    fun format(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || (trimmed[0] != '{' && trimmed[0] != '[')) return null
        return try {
            val reader = Reader(trimmed)
            val out = StringBuilder(trimmed.length * 2)
            reader.value(out, 0)
            reader.whitespace()
            if (reader.atEnd) out.toString() else null
        } catch (_: Invalid) {
            null
        }
    }

    private class Invalid : Exception()

    private class Reader(private val text: String) {
        private var position = 0

        val atEnd: Boolean get() = position >= text.length

        private fun peek(): Char = if (atEnd) END else text[position]

        private fun fail(): Nothing = throw Invalid()

        fun whitespace() {
            while (!atEnd && text[position].let { it == ' ' || it == '\t' || it == '\n' || it == '\r' }) position++
        }

        fun value(out: StringBuilder, depth: Int) {
            if (depth > MAX_DEPTH) fail()
            whitespace()
            when (peek()) {
                '{' -> container(out, depth, '}', member = true)
                '[' -> container(out, depth, ']', member = false)
                '"' -> string(out)
                't' -> literal(out, "true")
                'f' -> literal(out, "false")
                'n' -> literal(out, "null")
                else -> number(out)
            }
        }

        private fun container(out: StringBuilder, depth: Int, close: Char, member: Boolean) {
            out.append(text[position++])
            whitespace()
            if (peek() == close) {
                out.append(text[position++])
                return
            }
            out.append('\n')
            while (true) {
                indent(out, depth + 1)
                if (member) {
                    whitespace()
                    if (peek() != '"') fail()
                    string(out)
                    whitespace()
                    if (peek() != ':') fail()
                    position++
                    out.append(": ")
                }
                value(out, depth + 1)
                whitespace()
                when (peek()) {
                    ',' -> {
                        position++
                        out.append(",\n")
                    }
                    close -> {
                        position++
                        out.append('\n')
                        indent(out, depth)
                        out.append(close)
                        return
                    }
                    else -> fail()
                }
            }
        }

        private fun string(out: StringBuilder) {
            val start = position++
            while (true) {
                val char = peek()
                when {
                    char == END && atEnd -> fail()
                    char == '"' -> break
                    char == '\\' -> {
                        position++
                        when (peek()) {
                            '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> position++
                            'u' -> {
                                position++
                                repeat(4) { if (peek().isHexDigit()) position++ else fail() }
                            }
                            else -> fail()
                        }
                    }
                    char < ' ' -> fail()
                    else -> position++
                }
            }
            position++
            out.append(text, start, position)
        }

        private fun literal(out: StringBuilder, word: String) {
            if (!text.startsWith(word, position)) fail()
            position += word.length
            out.append(word)
        }

        private fun number(out: StringBuilder) {
            val start = position
            if (peek() == '-') position++
            if (peek() == '0') {
                position++
            } else {
                if (!peek().isAsciiDigit()) fail()
                while (peek().isAsciiDigit()) position++
            }
            if (peek() == '.') {
                position++
                if (!peek().isAsciiDigit()) fail()
                while (peek().isAsciiDigit()) position++
            }
            if (peek() == 'e' || peek() == 'E') {
                position++
                if (peek() == '+' || peek() == '-') position++
                if (!peek().isAsciiDigit()) fail()
                while (peek().isAsciiDigit()) position++
            }
            out.append(text, start, position)
        }

        private fun indent(out: StringBuilder, depth: Int) = repeat(depth) { out.append(INDENT) }

        private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

        private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        companion object {
            const val END: Char = '\u0000'
        }
    }
}
