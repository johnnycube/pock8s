package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.model.FieldNode
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/**
 * The bridge from the domain's neutral trees to the JSON tree the engine reads (0.5 design, section 2). It stays inside
 * this module: no JSON reaches the domain, and no descriptor type leaves.
 *
 * A [FieldNode.Masked] value becomes `null`, so a path finds nothing where a secret was. A [FieldNode.Numeric] keeps its
 * literal, so `1.0` stays `1.0`; a literal that is not a JSON number (a tree made by hand) becomes a string, so it can
 * never put raw JSON into a rendered body.
 */
internal object FieldNodes {
    /** Too deep for the conversion: deeper than [maxDepth] levels. The caller knows what that means for its tree. */
    class TooDeep(val pointer: String) : IllegalArgumentException("nested too deep")

    fun toJson(node: FieldNode.Fields, maxDepth: Int): JsonObject = convert(node, 1, maxDepth, "") as JsonObject

    @OptIn(ExperimentalSerializationApi::class)
    private fun convert(node: FieldNode, depth: Int, maxDepth: Int, pointer: String): JsonElement {
        if (depth > maxDepth) throw TooDeep(pointer)
        return when (node) {
            is FieldNode.Fields -> JsonObject(
                LinkedHashMap<String, JsonElement>(node.entries.size).apply {
                    for (field in node.entries) {
                        put(
                            field.name,
                            convert(field.value, depth + 1, maxDepth, "$pointer/${JsonPointer.escape(field.name)}"),
                        )
                    }
                },
            )
            is FieldNode.Items -> JsonArray(
                node.values.mapIndexed { index, value ->
                    convert(value, depth + 1, maxDepth, "$pointer/$index")
                },
            )
            is FieldNode.Text -> JsonPrimitive(node.value)
            is FieldNode.Numeric -> if (isJsonNumber(node.literal)) JsonUnquotedLiteral(node.literal) else JsonPrimitive(node.literal)
            is FieldNode.Bool -> JsonPrimitive(node.value)
            FieldNode.Null, is FieldNode.Masked -> JsonNull
        }
    }

    /**
     * Walks [root] without recursion and stops at the first limit it passes: more than [maxBytes] of JSON (keys, values
     * and punctuation, counted as written; a value an alias repeats counts each time it is repeated) or more than
     * [maxDepth] levels. Returns the problem and the pointer where it was seen, or null.
     */
    fun exceeds(root: FieldNode.Fields, maxBytes: Int, maxDepth: Int): Pair<Why, String>? {
        val stack = ArrayDeque<Triple<FieldNode, Int, String>>()
        stack.addLast(Triple(root, 1, ""))
        var bytes = 0L
        while (stack.isNotEmpty()) {
            val (node, depth, pointer) = stack.removeLast()
            if (depth > maxDepth) return Why(Code.TOO_DEEP, "$maxDepth") to pointer
            bytes += when (node) {
                is FieldNode.Fields -> {
                    node.entries.forEach { stack.addLast(Triple(it.value, depth + 1, "$pointer/${JsonPointer.escape(it.name)}")) }
                    2L + node.entries.sumOf { it.name.length + 4L }
                }
                is FieldNode.Items -> {
                    node.values.forEachIndexed { index, value -> stack.addLast(Triple(value, depth + 1, "$pointer/$index")) }
                    2L + node.values.size
                }
                is FieldNode.Text -> node.value.length + 2L
                is FieldNode.Numeric -> node.literal.length.toLong()
                is FieldNode.Bool -> 5L
                FieldNode.Null, is FieldNode.Masked -> 4L
            }
            if (bytes > maxBytes) return Why(Code.TOO_LARGE_READ, "${maxBytes / 1024}") to pointer
        }
        return null
    }

    /** RFC 8259's number: `-? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?`, scanned without a regex. */
    fun isJsonNumber(text: String): Boolean {
        var index = 0
        fun digits(): Int {
            val start = index
            while (index < text.length && text[index] in '0'..'9') index++
            return index - start
        }
        if (index < text.length && text[index] == '-') index++
        if (index >= text.length) return false
        if (text[index] == '0') {
            index++
        } else if (digits() == 0) {
            return false
        }
        if (index < text.length && text[index] == '.') {
            index++
            if (digits() == 0) return false
        }
        if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
            index++
            if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
            if (digits() == 0) return false
        }
        return index == text.length
    }
}
