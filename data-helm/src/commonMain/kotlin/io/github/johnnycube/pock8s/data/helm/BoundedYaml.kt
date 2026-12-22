package io.github.johnnycube.pock8s.data.helm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Renders a release's values as block YAML, as `helm get values` shows them, and stops as soon as the text would pass a
 * cap (M7-5): the same bound as the JSON renderer it replaced, with no YAML library. Indentation grows with depth, so a tree that is small
 * as JSON can render to hundreds of millions of characters: every piece is measured before it is added, never after the
 * text is made. The recursion is as deep as the tree, which the decoder measured ([JsonShape]) before it was parsed.
 *
 * The output is plain and safe rather than short: keys and strings are written plain only when nothing in them could be
 * read as anything else (a number, a boolean, null, a comment, an anchor, a flow collection, a key), and double-quoted
 * otherwise, with every control and format character escaped. A string of several lines becomes a literal block
 * (`|`, `|-`, `|+`) when its lines need no escape, else a quoted string with `\n`. Objects keep their order (Helm stores
 * them sorted), lists are not indented under their key, as Helm prints them.
 */
internal object BoundedYaml {
    private const val INDENT = 2

    /** The longest implicit key YAML reads (1024 characters); a longer one takes the explicit `? ` form. */
    private const val MAX_IMPLICIT_KEY = 1024

    /** The most characters one character of a string takes quoted (`\u0001`). */
    private const val WORST_ESCAPE = 6

    /** [element] as YAML, each line ending in a newline, or null when it would be longer than [maxChars]. */
    fun render(element: JsonElement, maxChars: Int): String? {
        val out = StringBuilder()
        val writer = Writer(out, maxChars)
        val done = when (element) {
            is JsonObject -> if (element.isEmpty()) writer.append("{}\n") else writer.entries(element, 0)
            is JsonArray -> if (element.isEmpty()) writer.append("[]\n") else writer.items(element, 0)
            is JsonPrimitive -> writer.scalar(element, 1) && writer.append("\n")
        }
        return if (done) out.toString() else null
    }

    private class Writer(private val out: StringBuilder, private val max: Int) {
        private val left: Long get() = max.toLong() - out.length

        fun append(text: String): Boolean {
            if (text.length > left) return false
            out.append(text)
            return true
        }

        private fun indent(depth: Int): Boolean {
            val width = depth.toLong() * INDENT
            if (width > left) return false
            repeat(depth * INDENT) { out.append(' ') }
            return true
        }

        /** The entries of a non-empty object, each on lines of its own at [depth]. */
        fun entries(node: JsonObject, depth: Int): Boolean {
            var first = true
            for ((key, value) in node) {
                if (!(if (first) true else indent(depth))) return false
                first = false
                val done = when {
                    keyWidth(key) > MAX_IMPLICIT_KEY -> explicit(key, value, depth)
                    else -> key(key) && append(":") && after(value, depth)
                }
                if (!done) return false
            }
            return true
        }

        /**
         * A key longer than YAML allows an implicit key (1024 characters) in the explicit form: `? key`, then `: value` on
         * the next line at the same indentation. A list under it goes one level deeper than the key.
         */
        private fun explicit(key: String, value: JsonElement, depth: Int): Boolean {
            if (!append("? ") || !key(key) || !append("\n") || !indent(depth) || !append(":")) return false
            return when (value) {
                is JsonArray -> when {
                    value.isEmpty() -> append(" []\n")
                    else -> append("\n") && indent(depth + 1) && items(value, depth + 1)
                }
                else -> after(value, depth)
            }
        }

        /** How many characters [text] takes as a key, plain or quoted. */
        private fun keyWidth(text: String): Long =
            if (Plain.allows(text)) text.length.toLong() else 2L + text.sumOf { Quote.width(it).toLong() }

        /** The items of a non-empty list, each `- ` at [depth]. */
        fun items(node: JsonArray, depth: Int): Boolean {
            node.forEachIndexed { index, item ->
                if (index > 0 && !indent(depth)) return false
                if (!append("-")) return false
                val done = when (item) {
                    is JsonObject -> if (item.isEmpty()) append(" {}\n") else append(" ") && entries(item, depth + 1)
                    is JsonArray -> if (item.isEmpty()) append(" []\n") else append(" ") && items(item, depth + 1)
                    is JsonPrimitive -> append(" ") && scalar(item, depth + 1) && append("\n")
                }
                if (!done) return false
            }
            return true
        }

        /** What follows a key's colon: a scalar on the same line, or a collection on the next lines. */
        private fun after(value: JsonElement, depth: Int): Boolean = when (value) {
            is JsonObject -> if (value.isEmpty()) append(" {}\n") else append("\n") && indent(depth + 1) && entries(value, depth + 1)
            // Helm prints a list at its key's indentation, not below it.
            is JsonArray -> if (value.isEmpty()) append(" []\n") else append("\n") && indent(depth) && items(value, depth)
            is JsonPrimitive -> append(" ") && scalar(value, depth + 1) && append("\n")
        }

        private fun key(text: String): Boolean = if (Plain.allows(text)) append(text) else quoted(text)

        /** A scalar; a literal block's lines are indented by [depth]. */
        fun scalar(value: JsonPrimitive, depth: Int): Boolean {
            if (value is JsonNull) return append("null")
            val content = value.content
            if (!value.isString) return append(content)
            return when {
                Plain.allows(content) -> append(content)
                Literal.allows(content) -> literal(content, depth)
                else -> quoted(content)
            }
        }

        /**
         * A literal block of [text], its lines at [depth]: measured whole before a character is added, since each of its
         * lines costs the indentation again.
         */
        private fun literal(text: String, depth: Int): Boolean {
            val trailing = text.length - text.trimEnd('\n').length
            val body = text.trimEnd('\n')
            val chomp = when (trailing) {
                0 -> "|-"
                1 -> "|"
                else -> "|+"
            }
            val lines = body.split('\n')
            val pad = depth.toLong() * INDENT
            val cost = chomp.length + 1 + lines.sumOf { (if (it.isEmpty()) 0 else pad) + it.length + 1 } + maxOf(0, trailing - 1)
            if (cost > left) return false
            out.append(chomp).append('\n')
            lines.forEachIndexed { index, line ->
                if (line.isNotEmpty()) repeat(depth * INDENT) { out.append(' ') }
                out.append(line)
                if (index < lines.lastIndex) out.append('\n')
            }
            // The caller ends the last line; the newlines kept by `|+` stand as empty lines.
            repeat(maxOf(0, trailing - 1)) { out.append('\n') }
            return true
        }

        /** [text] double-quoted, its length counted before it is made, so a value of control characters costs no more. */
        private fun quoted(text: String): Boolean {
            var length = 2L
            for (c in text) {
                length += Quote.width(c)
                if (length > left) return false
            }
            out.append('"')
            for (c in text) Quote.append(out, c)
            out.append('"')
            return true
        }
    }

    /** Which strings stand plain: a word that YAML reads as this text and nothing else. */
    private object Plain {
        private val RESERVED = setOf(
            "true", "false", "yes", "no", "on", "off", "y", "n", "null", "~",
        )

        fun allows(text: String): Boolean {
            if (text.isEmpty() || text.length > MAX_PLAIN) return false
            val first = text[0]
            if (!(first.isLetter() || first == '_' || first == '/')) return false
            if (text.last() == ' ' || text.last() == ':') return false
            if (text.lowercase() in RESERVED) return false
            for (index in text.indices) {
                val c = text[index]
                val allowed = c.isLetterOrDigit() || c in SAFE ||
                    (c == ' ' && text.getOrNull(index + 1) != '#') ||
                    (c == ':' && text.getOrNull(index + 1) != ' ')
                if (!allowed || Quote.needsEscape(c)) return false
            }
            return true
        }

        /** Characters that never start or end anything in a plain scalar after its first character. */
        private const val SAFE = "_./-+@=,;()~%"

        /** A longer word is quoted: plain or quoted, it is the same text. */
        private const val MAX_PLAIN = 1024
    }

    /** Which strings of several lines become a literal block: lines with no character to escape, none led by a space. */
    private object Literal {
        fun allows(text: String): Boolean {
            if ('\n' !in text) return false
            val body = text.trimEnd('\n')
            if (body.isEmpty() || body[0] == ' ' || body[0] == '\n') return false
            for (c in body) if (c != '\n' && (Quote.needsEscape(c) || c == '\t')) return false
            // A line of spaces only would change the block's indentation.
            return body.split('\n').none { it.isNotEmpty() && it.isBlank() }
        }
    }

    private object Quote {
        /**
         * Control, format and separator characters: never written as they are, so no line or direction changes, and no space
         * but the plain one (a no-break, em or ideographic space would read as one and be copied as another).
         */
        fun needsEscape(c: Char): Boolean =
            c < ' ' || c == '\u007f' || c in '\u0080'..'\u009f' || c == '\u2028' || c == '\u2029' ||
                (c != ' ' && c.category == CharCategory.SPACE_SEPARATOR) ||
                c.category == CharCategory.FORMAT || (!c.isSurrogate() && c.category == CharCategory.UNASSIGNED)

        fun width(c: Char): Int = when {
            c == '"' || c == '\\' || c == '\n' || c == '\t' || c == '\r' -> 2
            needsEscape(c) -> WORST_ESCAPE
            else -> 1
        }

        fun append(out: StringBuilder, c: Char) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\t' -> out.append("\\t")
                c == '\r' -> out.append("\\r")
                needsEscape(c) -> out.append("\\u").append(c.code.toString(HEX).padStart(4, '0'))
                else -> out.append(c)
            }
        }

        private const val HEX = 16
    }
}
