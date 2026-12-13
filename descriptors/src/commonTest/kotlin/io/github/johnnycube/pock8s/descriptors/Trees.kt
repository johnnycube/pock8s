package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** A JSON value as the domain's tree, as the gateway converts it. */
internal fun node(json: JsonElement): FieldNode = when (json) {
    is JsonObject -> FieldNode.Fields(json.entries.map { (name, value) -> Field(name, node(value)) })
    is JsonArray -> FieldNode.Items(json.map(::node))
    JsonNull -> FieldNode.Null
    is JsonPrimitive -> when {
        json.isString -> FieldNode.Text(json.content)
        json.booleanOrNull != null -> FieldNode.Bool(json.booleanOrNull == true)
        else -> FieldNode.Numeric(json.content)
    }
}

/**
 * [text] (JSON) as a tree whose every value stands on a line of its own, in document order, as block YAML writes it:
 * the root on line [firstLine], each entry and item on the next line. So a test knows the line of each pointer from
 * [linesOf] and can check a problem names exactly that line, not its parent's or its neighbour's.
 */
internal fun treeOf(text: String, firstLine: Int = 1): DescriptorTree {
    val json = Json.parseToJsonElement(text) as JsonObject
    return DescriptorTree(node(json) as FieldNode.Fields, linesOf(json, firstLine))
}

internal fun linesOf(json: JsonElement, firstLine: Int = 1): Map<String, Int> {
    val lines = LinkedHashMap<String, Int>()
    var line = firstLine
    fun walk(element: JsonElement, pointer: String) {
        lines[pointer] = line++
        when (element) {
            is JsonObject -> element.forEach { (key, value) -> walk(value, "$pointer/${JsonPointer.escape(key)}") }
            is JsonArray -> element.forEachIndexed { index, value -> walk(value, "$pointer/$index") }
            else -> Unit
        }
    }
    walk(json, "")
    return lines
}
