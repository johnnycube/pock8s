package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import kotlin.time.Instant

// How the demo writes the fields of an object, in the order they are given.

internal fun fields(vararg entries: Pair<String, FieldNode>) = FieldNode.Fields(entries.map { (name, value) -> Field(name, value) })

/** The fields that have a value; a server leaves the others out. */
internal fun present(vararg entries: Pair<String, FieldNode?>) =
    FieldNode.Fields(entries.mapNotNull { (name, value) -> value?.let { Field(name, it) } })

internal fun texts(map: Map<String, String>) = FieldNode.Fields(map.entries.sortedBy { it.key }.map { Field(it.key, text(it.value)) })

internal fun items(vararg values: FieldNode) = FieldNode.Items(values.toList())

internal fun text(value: String) = FieldNode.Text(value)

internal fun time(value: Instant) = FieldNode.Text(value.toString())

internal fun number(value: Number) = FieldNode.Numeric(value.toString())

/** Writes fields as JSON, for what the app reads as a server's bytes: a Helm release and the answers of the metrics API. */
internal object DemoJson {
    fun write(node: FieldNode): String = buildString { value(node) }

    private fun StringBuilder.value(node: FieldNode) {
        when (node) {
            is FieldNode.Fields -> list(node.entries, '{', '}') {
                quoted(it.name)
                append(':')
                value(it.value)
            }
            is FieldNode.Items -> list(node.values, '[', ']') { value(it) }
            is FieldNode.Text -> quoted(node.value)
            is FieldNode.Numeric -> append(node.literal)
            is FieldNode.Bool -> append(node.value.toString())
            FieldNode.Null, is FieldNode.Masked -> append("null")
        }
    }

    private fun <T> StringBuilder.list(values: List<T>, open: Char, close: Char, each: (T) -> Unit) {
        append(open)
        values.forEachIndexed { index, item ->
            if (index > 0) append(',')
            each(item)
        }
        append(close)
    }

    private fun StringBuilder.quoted(text: String) {
        append('"')
        for (char in text) {
            when {
                char == '"' || char == '\\' -> append('\\').append(char)
                char < ' ' -> append("\\u").append(char.code.toString(radix = 16).padStart(4, '0'))
                else -> append(char)
            }
        }
        append('"')
    }
}
