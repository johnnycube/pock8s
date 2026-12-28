package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.SecretMasking

/** Writes an object's fields as YAML, laid out as `kubectl get -o yaml` does it. */
internal object DemoYaml {
    fun write(content: FieldNode.Fields): String = buildString { writeFields(content, indent = 0, first = false) }

    /** [first]: the first entry stands on the line of a list item's dash, so it needs no indent of its own. */
    private fun StringBuilder.writeFields(node: FieldNode.Fields, indent: Int, first: Boolean) {
        node.entries.forEachIndexed { index, field ->
            if (index > 0 || !first) spaces(indent)
            append(scalar(field.name)).append(':')
            when (val value = field.value) {
                is FieldNode.Fields if value.entries.isNotEmpty() -> {
                    append('\n')
                    writeFields(value, indent + STEP, first = false)
                }
                is FieldNode.Items if value.values.isNotEmpty() -> {
                    append('\n')
                    writeItems(value, indent, first = false)
                }
                else -> append(' ').append(leaf(value, indent + STEP)).append('\n')
            }
        }
    }

    private fun StringBuilder.writeItems(node: FieldNode.Items, indent: Int, first: Boolean) {
        node.values.forEachIndexed { index, value ->
            if (index > 0 || !first) spaces(indent)
            append("- ")
            when (value) {
                is FieldNode.Fields if value.entries.isNotEmpty() -> writeFields(value, indent + STEP, first = true)
                is FieldNode.Items if value.values.isNotEmpty() -> writeItems(value, indent + STEP, first = true)
                else -> append(leaf(value, indent + STEP)).append('\n')
            }
        }
    }

    private fun StringBuilder.spaces(count: Int) = repeat(count) { append(' ') }

    private fun leaf(node: FieldNode, indent: Int): String = when (node) {
        is FieldNode.Text -> if (isBlock(node.value)) block(node.value, indent) else scalar(node.value)
        is FieldNode.Numeric -> node.literal
        is FieldNode.Bool -> node.value.toString()
        FieldNode.Null -> "null"
        is FieldNode.Masked -> scalar(SecretMasking.MASK)
        is FieldNode.Fields -> "{}"
        is FieldNode.Items -> "[]"
    }

    /** Several lines that end in one line break and hold nothing a literal block would lose. */
    private fun isBlock(text: String): Boolean = text.endsWith('\n') && !text.endsWith("\n\n") && !text.startsWith(' ') &&
        !text.startsWith('\n') && text.all { it == '\n' || it >= ' ' }

    private fun block(text: String, indent: Int): String =
        text.trimEnd('\n').lines().joinToString("\n", prefix = "|\n") { if (it.isEmpty()) "" else " ".repeat(indent) + it }

    /** Plain where YAML can only read it as this text, else in double quotes. */
    private fun scalar(text: String): String =
        if (isWord(text) || isAmount(text)) text else text.map(::escaped).joinToString("", "\"", "\"")

    private fun escaped(char: Char): String = when {
        char == '"' || char == '\\' -> "\\$char"
        char == '\n' -> "\\n"
        char < ' ' -> "\\x" + char.code.toString(radix = 16).padStart(2, '0')
        else -> char.toString()
    }

    /** Starts with a letter, so it is no number, date or symbol; a colon only inside a word, and no `#` at all. */
    private fun isWord(text: String): Boolean = text.lowercase() !in WORDS && text.isNotEmpty() &&
        (isLetter(text.first()) || text.first() == '/') &&
        !text.endsWith(' ') && text.indices.all { index ->
            val char = text[index]
            isLetter(char) || char in '0'..'9' || char in SIGNS || (char == ':' && index < text.lastIndex && text[index + 1] !in " :")
        }

    /** An amount with its unit, such as `250m` or `64Mi`. */
    private fun isAmount(text: String): Boolean {
        val unit = text.trimStart { it in '0'..'9' }
        return unit.length < text.length && unit in UNITS
    }

    private fun isLetter(char: Char): Boolean = char in 'a'..'z' || char in 'A'..'Z'

    private const val STEP = 2
    private const val SIGNS = " _./(),+-"
    private val UNITS = setOf("m", "Ki", "Mi", "Gi")

    /** What YAML reads as a truth value or as nothing. */
    private val WORDS = setOf("true", "false", "yes", "no", "on", "off", "y", "n", "null")
}
