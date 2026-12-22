package io.github.johnnycube.pock8s.ui.yaml

import androidx.compose.runtime.Immutable

/** What a span of a YAML line is, for highlighting. Plain scalars count as strings, as most editors show them. */
enum class YamlTokenKind { KEY, STRING, NUMBER, BOOLEAN, NULL, COMMENT, PUNCTUATION, META, TEXT }

/** A span `[start, end)` of [YamlLine.text]. */
@Immutable
data class YamlToken(val start: Int, val end: Int, val kind: YamlTokenKind)

@Immutable
data class YamlLine(val text: String, val indent: Int, val tokens: List<YamlToken>) {
    val isBlank: Boolean get() = text.isBlank()
}

/**
 * Line-based YAML highlighting. Block scalars (`key: |`) are tracked across lines, so a script or an embedded JSON in
 * a ConfigMap shows as text instead of being mistaken for keys.
 */
object YamlHighlighter {
    private val number = Regex("^[-+]?(\\d[\\d_]*)(\\.\\d+)?([eE][-+]?\\d+)?$|^0x[0-9a-fA-F]+$|^[-+]?\\.(inf|Inf|INF)$|^\\.(nan|NaN|NAN)$")
    private val booleans = setOf("true", "false", "True", "False", "TRUE", "FALSE")
    private val nulls = setOf("null", "Null", "NULL", "~")

    fun highlight(raw: List<String>): List<YamlLine> {
        val lines = ArrayList<YamlLine>(raw.size)
        // Indent of the key that opened a block scalar; deeper lines belong to it.
        var blockParent = -1
        for (text in raw) {
            val indent = text.length - text.trimStart(' ').length
            if (blockParent >= 0) {
                if (text.isBlank() || indent > blockParent) {
                    lines += YamlLine(
                        text,
                        indent,
                        if (text.isBlank()) emptyList() else listOf(YamlToken(indent, text.length, YamlTokenKind.STRING)),
                    )
                    continue
                }
                blockParent = -1
            }
            val tokens = ArrayList<YamlToken>()
            val opensBlock = tokenize(text, indent, tokens)
            if (opensBlock) blockParent = indent
            lines += YamlLine(text, indent, tokens)
        }
        return lines
    }

    /** Fills [tokens] for one line. Returns true when the line opens a block scalar. */
    private fun tokenize(text: String, indent: Int, tokens: MutableList<YamlToken>): Boolean {
        var position = indent
        if (position >= text.length) return false
        if (text[position] == '#') {
            tokens += YamlToken(position, text.length, YamlTokenKind.COMMENT)
            return false
        }
        val trimmed = text.substring(position).trimEnd()
        if (trimmed == "---" || trimmed == "...") {
            tokens += YamlToken(position, text.length, YamlTokenKind.META)
            return false
        }
        while (position < text.length && text[position] == '-' && (position + 1 == text.length || text[position + 1] == ' ')) {
            tokens += YamlToken(position, position + 1, YamlTokenKind.PUNCTUATION)
            position += 1
            while (position < text.length && text[position] == ' ') position++
        }
        if (position >= text.length) return false
        val colon = keyEnd(text, position)
        if (colon >= 0) {
            tokens += YamlToken(position, colon, YamlTokenKind.KEY)
            tokens += YamlToken(colon, colon + 1, YamlTokenKind.PUNCTUATION)
            position = colon + 1
            while (position < text.length && text[position] == ' ') position++
            if (position >= text.length) return false
        }
        return value(text, position, tokens)
    }

    /** Index of the `:` that ends a mapping key starting at [start], or -1. Quotes are respected. */
    private fun keyEnd(text: String, start: Int): Int {
        var index = start
        val quote = text[start]
        if (quote == '"' || quote == '\'') {
            index = closingQuote(text, start)
            if (index < 0) return -1
            index++
            return if (index < text.length && text[index] == ':' && (index + 1 == text.length || text[index + 1] == ' ')) index else -1
        }
        if (text[start] == '{' || text[start] == '[') return -1
        while (index < text.length) {
            val char = text[index]
            if (char == ':' && (index + 1 == text.length || text[index + 1] == ' ')) return index
            if (char == '#' && index > start && text[index - 1] == ' ') return -1
            index++
        }
        return -1
    }

    private fun closingQuote(text: String, start: Int): Int {
        val quote = text[start]
        var index = start + 1
        while (index < text.length) {
            val char = text[index]
            if (quote == '"' && char == '\\') {
                index += 2
                continue
            }
            if (char == quote) {
                if (quote == '\'' && index + 1 < text.length && text[index + 1] == '\'') {
                    index += 2
                    continue
                }
                return index
            }
            index++
        }
        return -1
    }

    private fun value(text: String, start: Int, tokens: MutableList<YamlToken>): Boolean {
        var position = start
        // Anchors, aliases and tags come before the value.
        while (position < text.length && (text[position] == '&' || text[position] == '*' || text[position] == '!')) {
            val end = text.indexOf(' ', position).let { if (it < 0) text.length else it }
            tokens += YamlToken(position, end, YamlTokenKind.META)
            position = end
            while (position < text.length && text[position] == ' ') position++
        }
        if (position >= text.length) return false
        val first = text[position]
        if (first == '|' || first == '>') {
            val end = commentStart(text, position).let { if (it < 0) text.length else it }
            tokens += YamlToken(position, text.substring(0, end).trimEnd().length, YamlTokenKind.PUNCTUATION)
            if (end < text.length) tokens += YamlToken(end, text.length, YamlTokenKind.COMMENT)
            return true
        }
        if (first == '"' || first == '\'') {
            val close = closingQuote(text, position)
            val end = if (close < 0) text.length else close + 1
            tokens += YamlToken(position, end, YamlTokenKind.STRING)
            trailingComment(text, end, tokens)
            return false
        }
        val comment = commentStart(text, position)
        val valueEnd = text.substring(0, if (comment < 0) text.length else comment).trimEnd().length
        if (valueEnd > position) {
            val scalar = text.substring(position, valueEnd)
            val kind = when {
                first == '{' || first == '[' -> YamlTokenKind.TEXT
                scalar in booleans -> YamlTokenKind.BOOLEAN
                scalar in nulls -> YamlTokenKind.NULL
                number.matches(scalar) -> YamlTokenKind.NUMBER
                else -> YamlTokenKind.STRING
            }
            tokens += YamlToken(position, valueEnd, kind)
        }
        if (comment >= 0) tokens += YamlToken(comment, text.length, YamlTokenKind.COMMENT)
        return false
    }

    private fun trailingComment(text: String, from: Int, tokens: MutableList<YamlToken>) {
        val comment = commentStart(text, from)
        if (comment >= 0) tokens += YamlToken(comment, text.length, YamlTokenKind.COMMENT)
    }

    /** A `#` starts a comment only after whitespace, so `color: #fff`-like values inside quotes stay values. */
    private fun commentStart(text: String, from: Int): Int {
        var index = from
        while (index < text.length) {
            if (text[index] == '#' && (index == 0 || text[index - 1] == ' ')) return index
            index++
        }
        return -1
    }
}
