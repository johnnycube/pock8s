package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The only values a body template may use. The app supplies them; a descriptor cannot add one, so a
 * template can never pull a field of the object other than its name, namespace and version, a Secret or the environment
 * into a request.
 */
enum class TemplateVariable(val key: String) {
    /** The wall clock as RFC 3339, for example for `reconcile.fluxcd.io/requestedAt`. */
    NOW("now"),

    /** The name of the object the action runs on. */
    NAME("name"),

    /** The namespace of the object the action runs on. */
    NAMESPACE("namespace"),

    /**
     * The same wall clock as [NOW], in UTC as 14 digits (`20261222093000`): a name can hold it, where `now`'s colons are no
     * name, so a create such as CloudNativePG's "Backup now" names a new object (owner decision on the 0.5 plan, question 3).
     */
    STAMP("stamp"),

    /**
     * The object's `metadata.resourceVersion` as it was read. A merge or strategic patch that sets it is conditional: the API
     * server answers 409 when the object changed since, so a patch whose `when` held on the object read is never merged into
     * a newer one. Argo CD's Sync uses it, as a running operation it would merge into may start at any moment.
     */
    RESOURCE_VERSION("resourceVersion"),
    ;

    companion object {
        fun forKey(key: String): TemplateVariable? = entries.firstOrNull { it.key == key }
    }
}

/** Limits that keep a hostile or broken descriptor from exhausting the parser, the renderer or the user. */
object DescriptorLimits {
    const val MAX_BYTES: Int = 64 * 1024
    const val MAX_DEPTH: Int = 16
    const val MAX_ALIASES: Int = 8
    const val MAX_COLUMNS: Int = 32
    const val MAX_RELATIONS: Int = 16

    /** The kinds one relation may name. */
    const val MAX_RELATION_KINDS: Int = 32

    /** The references one relation reads from an object; its list may hold more, which are counted, not read. */
    const val MAX_RELATION_TARGETS: Int = 50
    const val MAX_ACTIONS: Int = 16
    const val MAX_CONDITIONS: Int = 64
    const val MAX_JSON_PATCH_OPERATIONS: Int = 16
    const val MAX_PATH_LENGTH: Int = 512
    const val MAX_SECTIONS: Int = 8
    const val MAX_SECTION_FIELDS: Int = 16
    const val MAX_VERSIONS: Int = 8
    const val MAX_IN_VALUES: Int = 64

    /** Wildcards in one path, its filter's included (0.5 design, section 3). */
    const val MAX_WILDCARDS: Int = 4

    /** Node visits per row and descriptor, every path together; `first()` stops at the first value. */
    const val MAX_VISITS_PER_ROW: Int = 5_000
}

/**
 * JSON pointers (RFC 6901) as JSON patches use them. Decoding before comparing matters: a check for
 * `/metadata/finalizers` must not be fooled by an escaped spelling of the same location.
 */
object JsonPointer {
    /** Escapes one reference token, for example an annotation key `a/b` becomes `a~1b`. */
    fun escape(token: String): String = token.replace("~", "~0").replace("/", "~1")

    /** The decoded tokens, or null when [pointer] is not a valid pointer. `""` is the whole document. */
    fun decode(pointer: String): List<String>? {
        if (pointer.isEmpty()) return emptyList()
        if (!pointer.startsWith("/")) return null
        return pointer.substring(1).split('/').map { token ->
            val decoded = StringBuilder()
            var index = 0
            while (index < token.length) {
                val char = token[index]
                if (char == '~') {
                    when (token.getOrNull(index + 1)) {
                        '0' -> decoded.append('~')
                        '1' -> decoded.append('/')
                        else -> return null
                    }
                    index += 2
                } else {
                    decoded.append(char)
                    index++
                }
            }
            decoded.toString()
        }
    }
}

internal object Templates {
    /** `{{ name }}`, both braces escaped: Android's regex engine (ICU) refuses a bare `}` (`AndroidRegexArchitectureTest`). */
    private val placeholder = Regex("\\{\\{\\s*([A-Za-z0-9_.-]*)\\s*\\}\\}")

    /** Why [text] cannot be a template value: a variable outside [TemplateVariable] or a malformed placeholder. */
    fun problem(text: String): Why? {
        for (match in placeholder.findAll(text)) {
            val key = match.groupValues[1]
            if (TemplateVariable.forKey(key) == null) return unknown(key)
        }
        return if ("{{" in placeholder.replace(text, "")) Why(Code.MALFORMED_PLACEHOLDER) else null
    }

    private fun unknown(key: String) = Why(Code.UNKNOWN_VARIABLE, Texts.quote(key), TemplateVariable.entries.joinToString { it.key })

    fun hasPlaceholder(text: String): Boolean = "{{" in text || "}}" in text

    /** Fills placeholders in string values. Keys are never templated; the parser refuses placeholders there. */
    fun render(element: JsonElement, values: Map<TemplateVariable, String>): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { render(it.value, values) })
        is JsonArray -> JsonArray(element.map { render(it, values) })
        is JsonNull -> element
        is JsonPrimitive -> if (!element.isString) {
            element
        } else {
            JsonPrimitive(
                placeholder.replace(element.content) { match ->
                    val variable = TemplateVariable.forKey(match.groupValues[1])
                        ?: throw DescriptorException(null, unknown(match.groupValues[1]))
                    values[variable] ?: throw MissingVariable(variable)
                },
            )
        }
    }

    /** The object has no value for [variable], for example no namespace on a cluster-scoped object. */
    class MissingVariable(val variable: TemplateVariable) : IllegalStateException("No value for ${variable.key}")
}
