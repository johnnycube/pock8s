package io.github.johnnycube.pock8s.data.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Lenient readers over the JSON tree of the library. The library's own helpers are internal plumbing, so the adapter
// keeps these few: none throws on a missing or mistyped field, because objects come from clusters and differ.

internal fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it != JsonNull }?.content

internal fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()

internal fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.stringList(key: String): List<String> =
    array(key)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { primitive -> primitive != JsonNull }?.content }.orEmpty()
