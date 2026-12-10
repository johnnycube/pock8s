package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.pock8s.domain.model.FieldDescription
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldPosition
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The schemas of one OpenAPI v3 document (`/openapi/v3/apis/apps/v1`), parsed once and asked one field at a time.
 *
 * Nothing is converted ahead of a question: a lookup walks the path through `properties`, `items` and
 * `additionalProperties` and follows references as it meets them. A kind as large as a Pod therefore costs what its
 * path is long, and a schema that refers to itself (`JSONSchemaProps`) cannot make the walk endless, because the walk
 * ends with the path.
 *
 * Only `components.schemas` is read and kept. `paths`, about three quarters of a core document, never reaches the
 * JSON reader.
 */
internal class OpenApiDocument private constructor(
    /** The content hash the server listed the document under; null when it listed none. */
    val hash: String?,
    private val schemas: JsonObject,
) {
    /** Which schema describes which kind, read from `x-kubernetes-group-version-kind` once per document. */
    private val kinds: Map<GroupVersionKind, JsonObject> by lazy {
        buildMap {
            schemas.values.forEach { element ->
                val schema = element.asObjectOrNull() ?: return@forEach
                schema.array(GROUP_VERSION_KIND)?.forEach { entry ->
                    val kind = entry.asObjectOrNull() ?: return@forEach
                    val name = kind.string("kind") ?: return@forEach
                    val version = kind.string("version") ?: return@forEach
                    // A kind listed by several schemas keeps the first; the server lists a resource's own schema once.
                    getOrPut(GroupVersionKind(GroupKind(kind.string("group").orEmpty(), name), version)) { schema }
                }
            }
        }
    }

    fun lookup(gvk: GroupVersionKind, path: FieldPath): FieldLookup {
        val root = kinds[gvk] ?: return FieldLookup.Unavailable(SchemaUnavailable.NotPublished(gvk))
        var node = resolve(root)
        var position = FieldPosition.PROPERTY
        var required = false
        // The list or map an item or an entry belongs to: often the only description such a field has.
        var container: Resolved? = null
        path.steps.forEachIndexed { index, step ->
            val parent = node
            val child = when (step) {
                is FieldStep.Key -> {
                    val property = node.first { it.obj("properties") }?.obj(step.name)
                    if (property != null) {
                        position = FieldPosition.PROPERTY
                        required = step.name in node.first { schema -> schema.array("required") }.orEmpty().map { it.text() }
                        property
                    } else {
                        position = FieldPosition.MAP_ENTRY
                        required = false
                        node.first { it.obj("additionalProperties") }
                    }
                }
                FieldStep.Item -> {
                    position = FieldPosition.ITEM
                    required = false
                    node.first { it.obj("items") }
                }
            } ?: return FieldLookup.NotInSchema(gvk, path.take(index), node.keepsUnknownFields())
            container = parent.takeIf { position != FieldPosition.PROPERTY }
            node = resolve(child)
        }
        return FieldLookup.Described(describe(gvk, path, node, position, required, container))
    }

    /**
     * What the schema of [gvk] says about a whole object (M4-1 design 3.5): advice for an edit ([SchemaReading.hints],
     * a field the schema does not name or a value of another type, at most [maxHints]) and the key fields of the keyed
     * lists it holds. Advice only: the server's strict dry run decides. Null when the document has no schema of the
     * kind.
     *
     * A field is unknown only where the schema names the fields of its object and keeps no others
     * (`x-kubernetes-preserve-unknown-fields`, `additionalProperties`); a value is checked only where the schema gives
     * its type, `int-or-string` and `oneOf` included. Null values are never advice: the server reads them as absent.
     */
    fun read(gvk: GroupVersionKind, obj: JsonObject, maxHints: Int = MAX_HINTS): SchemaReading? {
        val root = kinds[gvk] ?: return null
        val hints = ArrayList<SchemaHint>()
        val keys = LinkedHashMap<FieldPath, List<String>>()
        var dropped = false

        fun hint(path: ObjectPath, kind: SchemaHint.Kind) {
            if (hints.size < maxHints) hints += SchemaHint(path, kind) else dropped = true
        }

        fun walk(node: Resolved, json: JsonElement, path: ObjectPath) {
            if (json == JsonNull) return
            val types = typesOf(node)
            if (types != null && !fits(json, types)) {
                hint(path, SchemaHint.Kind.TYPE_MISMATCH)
                return
            }
            when (json) {
                is JsonObject -> {
                    val properties = node.first { it.obj("properties") }
                    val additional = node.first { it["additionalProperties"] }
                    val keepsUnknown = node.any { it.boolean(PRESERVE_UNKNOWN) == true }
                    val closed = additional == null || (additional as? JsonPrimitive)?.booleanOrNull == false
                    for ((name, value) in json) {
                        val property = properties?.obj(name)
                        when {
                            property != null -> walk(resolve(property), value, path + ObjectPath.Step.Key(name))
                            additional is JsonObject -> walk(resolve(additional), value, path + ObjectPath.Step.Key(name))
                            properties != null && !keepsUnknown && closed ->
                                hint(path + ObjectPath.Step.Key(name), SchemaHint.Kind.UNKNOWN_FIELD)
                        }
                    }
                }
                is JsonArray -> {
                    node.first { it.array("x-kubernetes-list-map-keys") }
                        ?.mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { keys.getOrPut(path.field) { it } }
                    val items = node.first { it.obj("items") }?.let(::resolve) ?: return
                    json.forEachIndexed { index, item -> walk(items, item, path + ObjectPath.Step.Index(index)) }
                }
                else -> Unit
            }
        }
        walk(resolve(root), obj, ObjectPath.ROOT)
        return SchemaReading(hints, keys, dropped)
    }

    /** The JSON types a value may have here, or null when the schema does not say. */
    private fun typesOf(node: Resolved): Set<String>? {
        if (node.any { it.boolean("x-kubernetes-int-or-string") == true || it.string("format") == "int-or-string" }) {
            return setOf("integer", "string")
        }
        node.first { it.string("type") }?.let { return setOf(it) }
        val choices = node.first { it.array("oneOf") ?: it.array("anyOf") } ?: return null
        return choices.map { choice -> choice.asObjectOrNull()?.string("type") ?: return null }.toSet()
    }

    private fun fits(json: JsonElement, types: Set<String>): Boolean = when (json) {
        is JsonObject -> "object" in types
        is JsonArray -> "array" in types
        is JsonPrimitive -> when {
            json.isString -> "string" in types
            json.booleanOrNull != null -> "boolean" in types
            json.content.all { it.isDigit() || it == '-' } -> "integer" in types || "number" in types
            else -> "number" in types
        }
    }

    private fun describe(
        gvk: GroupVersionKind,
        path: FieldPath,
        node: Resolved,
        position: FieldPosition,
        required: Boolean,
        container: Resolved?,
    ): FieldDescription {
        val allowed = node.first { it.array("enum") }.orEmpty()
        val keys = node.first { it.array("x-kubernetes-list-map-keys") }.orEmpty()
        val own = node.written.description()
        // A type of its own name, when the field also says something of its own: kubectl prints both.
        val type = node.chain.drop(1).firstNotNullOfOrNull { it.description() }?.takeIf { own != null && it != own }
        val intOrString = node.any { it.boolean("x-kubernetes-int-or-string") == true || it.string("format") == "int-or-string" }
        return FieldDescription(
            gvk = gvk,
            path = path,
            position = position,
            // A CRD's int-or-string field names no type; kubectl calls it what it is.
            type = (typeOf(node.written, depth = 0) ?: INT_OR_STRING.takeIf { intOrString })?.literal(),
            format = node.first { it.string("format") }?.literal(),
            description = node.first { it.description() }?.take(FieldDescription.MAX_DESCRIPTION_LENGTH),
            typeName = type?.let { reference(node.written)?.substringAfterLast('.')?.literal() },
            typeDescription = type?.take(FieldDescription.MAX_DESCRIPTION_LENGTH),
            containerDescription = container?.first { it.description() }?.take(FieldDescription.MAX_DESCRIPTION_LENGTH),
            required = required,
            enumValues = allowed.take(FieldDescription.MAX_VALUES).map { it.text().literal() },
            moreEnumValues = (allowed.size - FieldDescription.MAX_VALUES).coerceAtLeast(0),
            default = node.first { it["default"] }?.let { Json.encodeToString(JsonElement.serializer(), it).literal() },
            listType = node.first { it.string("x-kubernetes-list-type") }?.literal(),
            listMapKeys = keys.take(FieldDescription.MAX_VALUES).map { it.text().literal() },
            mapType = node.first { it.string("x-kubernetes-map-type") }?.literal(),
            patchStrategy = node.first { it.string("x-kubernetes-patch-strategy") }?.literal(),
            patchMergeKey = node.first { it.string("x-kubernetes-patch-merge-key") }?.literal(),
            intOrString = intOrString,
            preservesUnknownFields = node.any { it.boolean(PRESERVE_UNKNOWN) == true },
            embeddedResource = node.any { it.boolean("x-kubernetes-embedded-resource") == true },
            immutable = node.any { schema ->
                schema.array("x-kubernetes-validations").orEmpty().any { rule ->
                    rule.asObjectOrNull()?.string("rule")?.filterNot(Char::isWhitespace) in IMMUTABLE_RULES
                }
            },
        )
    }

    /**
     * A schema as it is written at a field, followed by the types it refers to. What is written at the field counts
     * first: Kubernetes puts a field's own description beside the reference to its type, and the type has another.
     */
    private class Resolved(val chain: List<JsonObject>) {
        val written: JsonObject get() = chain.first()

        inline fun <T : Any> first(read: (JsonObject) -> T?): T? = chain.firstNotNullOfOrNull(read)

        inline fun any(test: (JsonObject) -> Boolean): Boolean = chain.any(test)

        /** The object can hold fields its schema does not name. */
        fun keepsUnknownFields(): Boolean = any {
            it.boolean(PRESERVE_UNKNOWN) == true || it.boolean("additionalProperties") == true
        }
    }

    private fun resolve(written: JsonObject): Resolved {
        val chain = ArrayList<JsonObject>(2)
        chain += written
        var current = written
        // A reference that leads back to itself, or a chain no real schema has, ends where it is.
        while (chain.size <= MAX_REFERENCES) {
            val target = reference(current)?.let { schemas.obj(it) } ?: break
            if (chain.any { it === target }) break
            chain += target
            current = target
        }
        return Resolved(chain)
    }

    /**
     * `$ref`, or the single `$ref` of an `allOf`, which is how v3 attaches a description to a referenced type. Only a
     * reference to a schema the document holds counts; a dangling one names nothing.
     */
    private fun reference(schema: JsonObject): String? {
        val direct = schema.string("\$ref") ?: schema.array("allOf")?.singleOrNull()?.asObjectOrNull()?.string("\$ref")
        return direct?.takeIf { it.startsWith(REF_PREFIX) }?.removePrefix(REF_PREFIX)?.takeIf { schemas.obj(it) != null }
    }

    private fun JsonObject.description(): String? = string("description")?.takeIf { it.isNotBlank() }

    /** A literal of the cluster is kept to what a screen draws and one character more, so the cut can be said. */
    private fun String.literal(): String = take(FieldDescription.MAX_LITERAL_LENGTH)

    /**
     * The type as `kubectl explain` writes it. A referenced type goes by the last part of its name
     * (`io.k8s.api.core.v1.Container` is `Container`); a list or a map names what it holds.
     */
    private fun typeOf(schema: JsonObject, depth: Int): String? {
        reference(schema)?.let { return it.substringAfterLast('.') }
        val type = schema.string("type")
        if (depth >= MAX_TYPE_DEPTH) return type
        return when (type) {
            "array" -> schema.obj("items")?.let { typeOf(it, depth + 1) }?.let { "[]$it" } ?: type
            "object" -> schema.obj("additionalProperties")?.let { typeOf(it, depth + 1) }?.let { "map[string]$it" } ?: type
            else -> type
        }
    }

    /** A JSON literal as text: a string without its quotes, anything else as written. */
    private fun JsonElement.text(): String =
        if (this is JsonPrimitive && this != JsonNull) content else Json.encodeToString(JsonElement.serializer(), this)

    companion object {
        private const val REF_PREFIX = "#/components/schemas/"
        private const val GROUP_VERSION_KIND = "x-kubernetes-group-version-kind"
        private const val PRESERVE_UNKNOWN = "x-kubernetes-preserve-unknown-fields"
        private const val INT_OR_STRING = "int-or-string"

        /** Advice beyond this many would bury the editor; the strict dry run names every field anyway. */
        const val MAX_HINTS = 50

        /** Kubernetes publishes one reference per field; a few more cover a CRD generator that chains them. */
        private const val MAX_REFERENCES = 8

        /** `map[string][]string` is as deep as real types go. */
        private const val MAX_TYPE_DEPTH = 4

        /** The CEL rule that says a value never changes, without its spaces. */
        private val IMMUTABLE_RULES = setOf("self==oldSelf", "oldSelf==self")

        /**
         * Reads the schemas out of a document's bytes. This is the expensive step, a megabyte and more for the core
         * group, so callers run it off the main thread and keep the result.
         *
         * Only `components.schemas` is given to the JSON reader. A reader that is told to ignore `paths` still reads
         * every string in it, and that is where the time and the memory go (see `SchemaCostTest`).
         */
        fun parse(body: ByteArray, hash: String?): OpenApiDocument {
            val schemas = schemasOf(body) ?: return OpenApiDocument(hash, JsonObject(emptyMap()))
            val parsed = try {
                Json.parseToJsonElement(body.decodeToString(schemas.first, schemas.last + 1))
            } catch (_: SerializationException) {
                throw KubeException.Decode("not an OpenAPI document")
            }
            return OpenApiDocument(hash, parsed.asObjectOrNull() ?: JsonObject(emptyMap()))
        }

        /**
         * What is worth keeping of a document: `components.schemas`, as the server wrote it. `paths`, three quarters
         * of a core document, describes the API's operations, which no description is read from, and
         * `components.securitySchemes` how to authenticate, which no description needs either. Null when the
         * document has no schemas; then there is nothing to keep. [parse] reads the result like the whole.
         */
        fun schemasOnly(body: ByteArray): ByteArray? {
            val schemas = schemasOf(body) ?: return null
            return KEPT_PREFIX + body.copyOfRange(schemas.first, schemas.last + 1) + KEPT_SUFFIX
        }

        private fun schemasOf(body: ByteArray): IntRange? {
            val components = JsonMember.find(body, "components") ?: return null
            return JsonMember.find(body, "schemas", from = components.first)
        }

        private val KEPT_PREFIX = "{\"components\":{\"schemas\":".encodeToByteArray()
        private val KEPT_SUFFIX = "}}".encodeToByteArray()
    }
}

/**
 * What a schema says about one object: advice for an edit, and the key fields of its keyed lists by schema path.
 * [truncated] when there was more advice than [OpenApiDocument.MAX_HINTS].
 */
internal class SchemaReading(val hints: List<SchemaHint>, val listKeys: Map<FieldPath, List<String>>, val truncated: Boolean) {
    override fun toString(): String = "SchemaReading(${hints.size} hints, ${listKeys.size} keyed lists)"
}

/** One piece of advice at [path]. The path names fields of the edited text, never a value. */
internal class SchemaHint(val path: ObjectPath, val kind: Kind) {
    enum class Kind { UNKNOWN_FIELD, TYPE_MISMATCH }

    override fun toString(): String = "SchemaHint($kind)"
}

/**
 * Finds one member of the JSON object a document is, without reading the others: strings are stepped over and
 * brackets counted, nothing is decoded. What is stepped over is not checked; the member that is found goes to the
 * real reader, which is. UTF-8 keeps every byte of a multi-byte character above the ASCII range, so comparing bytes
 * with quotes and brackets is safe.
 */
internal object JsonMember {
    /**
     * Where the value of the member [name] lies in the object that starts at [from] in [body] (the document itself by
     * default); null when there is none or no object starts there.
     */
    fun find(body: ByteArray, name: String, from: Int = 0): IntRange? {
        val key = name.encodeToByteArray()
        var at = skipSpace(body, from)
        if (at >= body.size || body[at] != OPEN_OBJECT) return null
        at++
        while (true) {
            at = skipSpace(body, at)
            if (at < body.size && body[at] == COMMA) at = skipSpace(body, at + 1)
            if (at >= body.size || body[at] != QUOTE) return null
            val keyEnd = endOfString(body, at) ?: return null
            val found = keyEnd - at - 2 == key.size && key.indices.all { body[at + 1 + it] == key[it] }
            at = skipSpace(body, keyEnd)
            if (at >= body.size || body[at] != COLON) return null
            at = skipSpace(body, at + 1)
            val valueEnd = endOfValue(body, at) ?: return null
            if (found) return at until valueEnd
            at = valueEnd
        }
    }

    private fun skipSpace(body: ByteArray, from: Int): Int {
        var at = from
        while (at < body.size && (body[at] == SPACE || body[at] == TAB || body[at] == LINE_FEED || body[at] == CARRIAGE_RETURN)) at++
        return at
    }

    /** The index after the closing quote of the string that opens at [from]. */
    private fun endOfString(body: ByteArray, from: Int): Int? {
        var at = from + 1
        while (at < body.size) {
            when (body[at]) {
                BACKSLASH -> at += 2
                QUOTE -> return at + 1
                else -> at++
            }
        }
        return null
    }

    /** The index after the value that starts at [from]: a string, an object or array with all it holds, or a literal. */
    private fun endOfValue(body: ByteArray, from: Int): Int? {
        if (from >= body.size) return null
        if (body[from] == QUOTE) return endOfString(body, from)
        var depth = 0
        var at = from
        while (at < body.size) {
            when (body[at]) {
                QUOTE -> {
                    at = endOfString(body, at) ?: return null
                    continue
                }
                OPEN_OBJECT, OPEN_ARRAY -> depth++
                CLOSE_OBJECT, CLOSE_ARRAY -> {
                    // The bracket that closes the document ends a literal that was its last member.
                    if (depth == 0) return at.takeIf { it > from }
                    if (--depth == 0) return at + 1
                }
                COMMA -> if (depth == 0) return at.takeIf { it > from }
            }
            at++
        }
        return null
    }

    private const val QUOTE = '"'.code.toByte()
    private const val BACKSLASH = '\\'.code.toByte()
    private const val OPEN_OBJECT = '{'.code.toByte()
    private const val CLOSE_OBJECT = '}'.code.toByte()
    private const val OPEN_ARRAY = '['.code.toByte()
    private const val CLOSE_ARRAY = ']'.code.toByte()
    private const val COMMA = ','.code.toByte()
    private const val COLON = ':'.code.toByte()
    private const val SPACE = ' '.code.toByte()
    private const val TAB = '\t'.code.toByte()
    private const val LINE_FEED = '\n'.code.toByte()
    private const val CARRIAGE_RETURN = '\r'.code.toByte()
}
