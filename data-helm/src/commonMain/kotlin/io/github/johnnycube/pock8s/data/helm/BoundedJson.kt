package io.github.johnnycube.pock8s.data.helm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Renders JSON indented by four spaces, as kotlinx's pretty printer does, and stops as soon as the text would pass a cap.
 * Indentation grows with depth, so a tree that is small as compact JSON (a value 126 levels deep, repeated) can render to
 * hundreds of millions of characters: the size is checked before every piece is added, never after the text is made. The
 * recursion is as deep as the tree, which the decoder measured ([JsonShape]) before it was parsed.
 */
internal object BoundedJson {
    private const val INDENT = "    "

    /** The most characters one character of a string takes quoted (`\u0001`). */
    private const val WORST_ESCAPE = 6

    /** [element] rendered, or null when it would be longer than [maxChars]. */
    fun render(element: JsonElement, maxChars: Int): String? {
        val out = StringBuilder()
        return if (Writer(out, maxChars).value(element, 0)) out.toString() else null
    }

    private class Writer(private val out: StringBuilder, private val max: Int) {
        private fun append(text: String): Boolean {
            if (out.length.toLong() + text.length > max) return false
            out.append(text)
            return true
        }

        private fun newline(depth: Int): Boolean {
            if (out.length.toLong() + 1 + INDENT.length.toLong() * depth > max) return false
            out.append('\n')
            repeat(depth) { out.append(INDENT) }
            return true
        }

        fun value(element: JsonElement, depth: Int): Boolean = when (element) {
            is JsonObject -> container(element.entries.toList(), depth, "{", "}") { (key, child) ->
                primitive(JsonPrimitive(key)) && append(": ") && value(child, depth + 1)
            }
            is JsonArray -> container(element, depth, "[", "]") { value(it, depth + 1) }
            is JsonPrimitive -> primitive(element)
        }

        private fun <T> container(items: List<T>, depth: Int, open: String, close: String, item: (T) -> Boolean): Boolean {
            if (items.isEmpty()) return append(open + close)
            if (!append(open)) return false
            items.forEachIndexed { index, it ->
                if (index > 0 && !append(",")) return false
                if (!newline(depth + 1) || !item(it)) return false
            }
            return newline(depth) && append(close)
        }

        /**
         * A value is measured before it is quoted, so a long one is not copied only to be refused: a string by its quoted
         * length, counted without making it (a control character takes up to six characters quoted, `\u0001`), so a value
         * of control characters cannot cost six times the cap.
         */
        private fun primitive(element: JsonPrimitive): Boolean {
            val left = max.toLong() - out.length
            val content = element.content
            if (content.length > left) return false
            if (element.isString && quotedLength(content, left) > left) return false
            return append(element.toString())
        }

        /** The length of [text] quoted as JSON, counted up to just past [limit]. */
        private fun quotedLength(text: String, limit: Long): Long {
            var length = 2L
            for (c in text) {
                length += when {
                    c == '"' || c == '\\' || c == '\n' || c == '\r' || c == '\t' || c == '\b' || c == '\u000C' -> 2
                    c < ' ' -> WORST_ESCAPE
                    else -> 1
                }
                if (length > limit) return length
            }
            return length
        }
    }
}
