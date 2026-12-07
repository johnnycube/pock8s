package io.github.johnnycube.pock8s.domain.model

/**
 * Where a field sits in an object, from the object's root: `spec.template.spec.containers[].image`.
 *
 * A list position carries no index, because a schema describes every item of a list alike. Keys are taken as they
 * are in the object, so a path also names an entry of a map (`metadata.labels.app`).
 */
data class FieldPath(val steps: List<FieldStep>) {
    constructor(vararg keys: String) : this(keys.map { FieldStep.Key(it) })

    val isEmpty: Boolean get() = steps.isEmpty()

    /** The field's own name: its key, followed by `[]` when the path ends at an item of that list. */
    val name: String
        get() {
            val key = steps.indexOfLast { it is FieldStep.Key }
            return if (key < 0) text else FieldPath(steps.subList(key, steps.size)).text
        }

    /** The path as kubectl and the API reference write it. Keys are not quoted: this is for reading. */
    val text: String
        get() = buildString {
            steps.forEach { step ->
                when (step) {
                    is FieldStep.Key -> {
                        if (isNotEmpty()) append('.')
                        append(step.name)
                    }
                    FieldStep.Item -> append("[]")
                }
            }
        }

    operator fun plus(step: FieldStep): FieldPath = FieldPath(steps + step)

    operator fun plus(other: FieldPath): FieldPath = FieldPath(steps + other.steps)

    /** The first [count] steps. */
    fun take(count: Int): FieldPath = FieldPath(steps.take(count))

    /** One string per step, for saved state. [decode] reads it back. */
    fun encode(): List<String> = steps.map { step ->
        when (step) {
            is FieldStep.Key -> KEY_PREFIX + step.name
            FieldStep.Item -> ITEM
        }
    }

    companion object {
        private const val KEY_PREFIX = "k"
        private const val ITEM = "i"

        fun decode(encoded: List<String>): FieldPath? {
            val steps = encoded.map { text ->
                when {
                    text == ITEM -> FieldStep.Item
                    text.startsWith(KEY_PREFIX) -> FieldStep.Key(text.substring(KEY_PREFIX.length))
                    else -> return null
                }
            }
            return FieldPath(steps)
        }
    }
}

sealed interface FieldStep {
    /** A field of an object or an entry of a map. */
    data class Key(val name: String) : FieldStep

    /** Any item of a list. */
    data object Item : FieldStep
}

/** How the schema reaches a field from its parent. */
enum class FieldPosition {
    /** A named property of an object. */
    PROPERTY,

    /** An item of a list (`items`). */
    ITEM,

    /** An entry of a map (`additionalProperties`): the schema describes every value alike, whatever its key. */
    MAP_ENTRY,
}

/**
 * What the server's OpenAPI v3 schema says about one field. Every member is taken from the schema; nothing is
 * derived from the kind or guessed, so a member the schema leaves out is null, empty or false here.
 *
 * All text comes from the cluster (a CRD's author writes it) and is untrusted.
 */
data class FieldDescription(
    /** The kind and version whose schema was read. */
    val gvk: GroupVersionKind,
    val path: FieldPath,
    val position: FieldPosition,
    /**
     * The type as `kubectl explain` writes it: `string`, `[]Container`, `map[string]string`, `PodSpec`. A referenced
     * type goes by the last part of its name. Null when the schema names none.
     */
    val type: String? = null,
    val format: String? = null,
    /**
     * The description on the field itself, or else the one of the type it refers to. At most
     * [MAX_DESCRIPTION_LENGTH] characters: one more than a screen draws, so the screen can say that it cut.
     */
    val description: String? = null,
    /**
     * When the field has a description of its own and refers to a named type that has another: that type's name and
     * description, which `kubectl explain` prints after the field's.
     */
    val typeName: String? = null,
    val typeDescription: String? = null,
    /**
     * For an item of a list or an entry of a map: the description of the list or map that holds it, which is often the
     * only one there is (`metadata.labels.app` has none of its own).
     */
    val containerDescription: String? = null,
    /** The parent lists this property as required. */
    val required: Boolean = false,
    /** Allowed values, as JSON literals without the quotes of strings; the first [MAX_VALUES] of them. */
    val enumValues: List<String> = emptyList(),
    /** How many allowed values the schema lists beyond [enumValues]. */
    val moreEnumValues: Int = 0,
    /**
     * The default as a JSON literal, for example `"Always"`, `1` or `{}`. Type, format, default, allowed values and
     * list keys are each at most [MAX_LITERAL_LENGTH] characters.
     */
    val default: String? = null,
    /** `x-kubernetes-list-type`: `atomic`, `set` or `map`. */
    val listType: String? = null,
    /** `x-kubernetes-list-map-keys`: what identifies an item of a `map` list. */
    val listMapKeys: List<String> = emptyList(),
    /** `x-kubernetes-map-type`: `atomic` or `granular`. */
    val mapType: String? = null,
    /** `x-kubernetes-patch-strategy` of built-in types. */
    val patchStrategy: String? = null,
    /** `x-kubernetes-patch-merge-key` of built-in types. */
    val patchMergeKey: String? = null,
    /** `x-kubernetes-int-or-string`, or the format `int-or-string` of the built-in type. */
    val intOrString: Boolean = false,
    /** `x-kubernetes-preserve-unknown-fields`: the server keeps fields the schema does not name. */
    val preservesUnknownFields: Boolean = false,
    /** `x-kubernetes-embedded-resource`: the value is a whole object with `apiVersion`, `kind` and `metadata`. */
    val embeddedResource: Boolean = false,
    /** A validation rule of the schema is exactly `self == oldSelf`: the value cannot change once set. */
    val immutable: Boolean = false,
) {
    companion object {
        /**
         * Allowed values and list keys beyond this are counted or dropped, not carried: Kubernetes' own longest enum
         * has seven values, and a CRD's author decides how long a schema's is.
         */
        const val MAX_VALUES: Int = 64

        /** Kubernetes' longest description is under 2,400 characters; a CRD's author decides how long theirs is. */
        const val MAX_DESCRIPTION_LENGTH: Int = 16_385

        /** A type, a format, a default or one allowed value is a literal to glance at, not a document. */
        const val MAX_LITERAL_LENGTH: Int = 1_025
    }
}

/** The answer to "what does the schema say about this field". Failures of the request itself are an `Outcome.Failure`. */
sealed interface FieldLookup {
    data class Described(val description: FieldDescription) : FieldLookup

    /**
     * The kind has a schema and the field is not in it. [nearest] is the deepest part of the path the schema does
     * describe (empty for the kind itself); [nearestKeepsUnknownFields] when that part says it keeps unknown fields,
     * which is why the object can hold the field at all.
     */
    data class NotInSchema(
        val gvk: GroupVersionKind,
        val nearest: FieldPath,
        val nearestKeepsUnknownFields: Boolean,
    ) : FieldLookup

    data class Unavailable(val reason: SchemaUnavailable) : FieldLookup
}

/** Why a cluster has no schema to read a description from. Each is said on screen; none is an error of the app. */
sealed interface SchemaUnavailable {
    /** The server does not serve `/openapi/v3` (Kubernetes before 1.27 unless enabled, or switched off). */
    data object NoOpenApiV3 : SchemaUnavailable

    /** The server serves OpenAPI v3 but nothing for this kind, as an aggregated API that publishes none. */
    data class NotPublished(val gvk: GroupVersionKind) : SchemaUnavailable

    /** The user may not read [url], a non-resource URL such as `/openapi/v3/apis/apps/v1`. */
    data class Forbidden(val url: String) : SchemaUnavailable

    /**
     * The document at [url] is [bytes] long, more than the app reads ([limit]): a group version with that much schema
     * would cost more memory than one description is worth, and would not fit the store either.
     */
    data class TooLarge(val url: String, val bytes: Long, val limit: Long) : SchemaUnavailable
}
