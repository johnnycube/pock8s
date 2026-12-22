package io.github.johnnycube.pock8s.feature.detail.edit

import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ObjectPath

/**
 * The text of a masked object for the line diff (M4-1 design 3.7): block YAML, one value per line, with the noise left
 * out that the change list leaves out too (managed fields, resource version, generation, status behind a subresource).
 * A masked value is drawn by [masked] from its length alone, never its value; two masked values of the same length
 * read the same, so a value changed at the same length shows in the change list (by its fingerprint), not here.
 */
internal object TreeText {
    fun lines(content: FieldNode.Fields, noise: Noise, masked: (Int?) -> String): List<String> {
        val out = ArrayList<String>()
        fields(content, ObjectPath(emptyList()), 0, noise, masked, out)
        return out
    }

    private fun fields(
        node: FieldNode.Fields,
        path: ObjectPath,
        indent: Int,
        noise: Noise,
        masked: (Int?) -> String,
        out: MutableList<String>,
    ) {
        for (field in node.entries) {
            val at = path + ObjectPath.Step.Key(field.name)
            if (noise.covers(at)) continue
            entry(key(field.name), field.value, at, indent, noise, masked, out)
        }
    }

    private fun entry(
        head: String,
        value: FieldNode,
        path: ObjectPath,
        indent: Int,
        noise: Noise,
        masked: (Int?) -> String,
        out: MutableList<String>,
    ) {
        val pad = " ".repeat(indent)
        when (value) {
            is FieldNode.Fields -> if (value.entries.isEmpty()) {
                out += "$pad$head: {}"
            } else {
                out += "$pad$head:"
                fields(value, path, indent + 2, noise, masked, out)
            }
            is FieldNode.Items -> if (value.values.isEmpty()) {
                out += "$pad$head: []"
            } else {
                out += "$pad$head:"
                items(value, path, indent, noise, masked, out)
            }
            else -> out += "$pad$head: ${scalar(value, masked)}"
        }
    }

    private fun items(
        node: FieldNode.Items,
        path: ObjectPath,
        indent: Int,
        noise: Noise,
        masked: (Int?) -> String,
        out: MutableList<String>,
    ) {
        val pad = " ".repeat(indent)
        node.values.forEachIndexed { index, item ->
            val at = path + ObjectPath.Step.Index(index)
            when (item) {
                is FieldNode.Fields -> {
                    val start = out.size
                    fields(item, at, indent + 2, noise, masked, out)
                    if (out.size == start) {
                        out += "$pad- {}"
                    } else {
                        out[start] = "$pad- " + out[start].substring(indent + 2)
                    }
                }
                is FieldNode.Items -> {
                    out += "$pad-"
                    items(item, at, indent + 2, noise, masked, out)
                }
                else -> out += "$pad- ${scalar(item, masked)}"
            }
        }
    }

    private fun key(name: String): String = if (PLAIN.matches(name)) name else quote(name)

    private fun scalar(value: FieldNode, masked: (Int?) -> String): String = when (value) {
        is FieldNode.Text -> {
            val text = value.value
            if (PLAIN.matches(text) && text !in RESERVED && !NUMBER.matches(text)) text else quote(text)
        }
        is FieldNode.Numeric -> value.literal
        is FieldNode.Bool -> value.value.toString()
        FieldNode.Null -> "null"
        is FieldNode.Masked -> masked(value.length)
        is FieldNode.Fields -> "{}"
        is FieldNode.Items -> "[]"
    }

    private fun quote(text: String): String = buildString {
        append('"')
        for (char in text) {
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\t' -> append("\\t")
                '\r' -> append("\\r")
                else -> append(char)
            }
        }
        append('"')
    }

    private val PLAIN = Regex("[A-Za-z0-9_./@$-][^:#\\n\\r\\t\"'\\\\]*(?<! )")
    private val NUMBER = Regex("[-+]?(\\.?[0-9].*|0x.*|\\.inf|\\.nan)", RegexOption.IGNORE_CASE)
    private val RESERVED = setOf(
        "true", "false", "null", "yes", "no", "on", "off", "y", "n", "~", "True", "False", "Null", "NULL", "TRUE", "FALSE",
    )
}
