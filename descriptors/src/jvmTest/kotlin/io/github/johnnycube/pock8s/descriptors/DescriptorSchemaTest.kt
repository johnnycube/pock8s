package io.github.johnnycube.pock8s.descriptors

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The published schema (`descriptors/schema`) and the parser know the same keys: each `$defs` entry with properties is a
 * place of [DescriptorKeys.TABLE], with exactly its keys, in its order, and refuses any other key. No validator library:
 * the schema is for authors' editors, the parser is the authority, and this keeps the two from drifting.
 */
class DescriptorSchemaTest {
    private val schema = Json.parseToJsonElement(File("schema/resource-descriptor-v1alpha1.schema.json").readText()) as JsonObject
    private val defs = schema.getValue("\$defs") as JsonObject

    @Test
    fun theSchemasKeysAreTheParsersKeyTable() {
        val places = defs.filterValues { (it as JsonObject).containsKey("properties") }
        assertEquals(DescriptorKeys.TABLE.keys, places.keys)
        for ((place, keys) in DescriptorKeys.TABLE) {
            val def = places.getValue(place) as JsonObject
            assertEquals(keys, (def.getValue("properties") as JsonObject).keys.toList(), place)
            assertEquals(JsonPrimitive(false), def["additionalProperties"], "$place refuses other keys")
        }
        assertEquals("#/\$defs/${DescriptorKeys.DESCRIPTOR}", schema.getValue("\$ref").jsonPrimitive.content)
    }

    @Test
    fun theSchemasWordsAreTheParsers() {
        val formats = (defs.getValue("format") as JsonObject).getValue("enum") as JsonArray
        assertEquals(DescriptorKeys.FORMATS, formats.map { it.jsonPrimitive.content })
        assertEquals(DescriptorParser.HEALTH_STATES.keys.toList(), DescriptorKeys.TABLE.getValue(DescriptorKeys.HEALTH))
        val name = defs.getValue("name") as JsonObject
        assertEquals(Texts.MAX_NAME.toString(), name.getValue("maxLength").jsonPrimitive.content)
        val path = defs.getValue("path") as JsonObject
        assertEquals(DescriptorLimits.MAX_PATH_LENGTH.toString(), path.getValue("maxLength").jsonPrimitive.content)
        val apiVersion = (
            (
                defs.getValue(
                    "descriptor",
                ) as JsonObject
                ).getValue("properties") as JsonObject
            ).getValue("apiVersion") as JsonObject
        assertEquals(DescriptorParser.API_VERSION, apiVersion.getValue("const").jsonPrimitive.content)
    }
}
