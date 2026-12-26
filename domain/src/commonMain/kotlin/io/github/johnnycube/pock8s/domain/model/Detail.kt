package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import kotlin.time.Instant

/**
 * Object content as a neutral tree (decision 0001: no JSON in the domain).
 *
 * The adapter converts the library's JSON into this tree after applying its size and depth limits and after dropping
 * `managedFields`. Numbers keep their literal text, so nothing is lost to floating point. [Masked] stands where a
 * secret value was; the UI shows it as hidden and never receives the value.
 */
sealed interface FieldNode {
    data class Fields(val entries: List<Field>) : FieldNode {
        operator fun get(name: String): FieldNode? = entries.firstOrNull { it.name == name }?.value

        /** Follows object keys. Returns null as soon as a step is missing or not an object. */
        fun at(vararg path: String): FieldNode? {
            var node: FieldNode = this
            for (step in path) node = (node as? Fields)?.get(step) ?: return null
            return node
        }

        companion object {
            val Empty: Fields = Fields(emptyList())
        }
    }

    data class Items(val values: List<FieldNode>) : FieldNode

    data class Text(val value: String) : FieldNode

    data class Numeric(val literal: String) : FieldNode

    data class Bool(val value: Boolean) : FieldNode

    data object Null : FieldNode

    /**
     * A secret value that was removed. [length] is the size of the value in bytes when known, decoded where it was base64,
     * as `kubectl describe secret` counts it. [fingerprint] tells two
     * masked values apart without holding either: a keyed hash under a key of this process (`MaskFingerprints`), so
     * a diff can say "unchanged" or "changed by the server" about a value it never saw. Null when it was not taken.
     */
    data class Masked(val length: Int? = null, val fingerprint: String? = null) : FieldNode
}

data class Field(val name: String, val value: FieldNode)

/** What the detail view shows. Conventions every controller follows are lifted out of [content]. */
data class ObjectDetail(
    val ref: ObjectRef,
    val uid: String,
    val resourceVersion: String?,
    val generation: Long? = null,
    val createdAt: Instant? = null,
    val deletionRequestedAt: Instant? = null,
    val labels: Map<String, String> = emptyMap(),
    val annotations: Map<String, String> = emptyMap(),
    val owners: List<OwnerRef> = emptyList(),
    val finalizers: List<String> = emptyList(),
    val conditions: List<ConditionView> = emptyList(),
    val health: HealthVerdict = HealthVerdict.Unknown,
    /** The whole object without `managedFields`, including `metadata`, `spec` and `status`. */
    val content: FieldNode.Fields = FieldNode.Fields.Empty,
) {
    val spec: FieldNode? get() = content["spec"]
    val status: FieldNode? get() = content["status"]
}

/** State of one observed object. Same distinctness rule as [ListState]. */
sealed interface ObjectState {
    data object Loading : ObjectState

    data class Ready(val detail: ObjectDetail) : ObjectState

    /** Absent on the server: deleted while observed ([lastKnown] set) or never there ([lastKnown] null). */
    data class Deleted(val lastKnown: ObjectDetail?) : ObjectState

    data class Forbidden(val failure: KubeFailure.Forbidden) : ObjectState

    /** See [ListState.Unreachable], also for [reconnecting]. */
    data class Unreachable(
        val stale: ObjectDetail?,
        val since: Instant,
        val cause: KubeFailure,
        val reconnecting: Boolean = true,
    ) : ObjectState

    data class Failed(val failure: KubeFailure) : ObjectState
}

/**
 * What must be hidden before object content reaches the screen or a YAML text. Passed to the YAML adapter and
 * applied by the domain itself to every [ObjectDetail], so a forgotten adapter rule cannot leak a Secret.
 */
data class MaskingPolicy(
    /** Top-level fields whose values are replaced, for example `data` of a Secret. */
    val maskedFields: Set<String>,
    /** Annotations whose values are replaced. */
    val maskedAnnotations: Set<String>,
    /** Every annotation's value is replaced, whatever its key. */
    val maskEveryAnnotation: Boolean = false,
    /** `metadata.managedFields` is noise for people and is always dropped. */
    val dropManagedFields: Boolean = true,
) {
    /** Whether the value of the annotation [key] is replaced. */
    fun hidesAnnotation(key: String): Boolean = maskEveryAnnotation || key in maskedAnnotations
}

object SecretMasking {
    const val LAST_APPLIED: String = "kubectl.kubernetes.io/last-applied-configuration"

    /**
     * The last-applied annotation repeats the whole object, Secret data included, so it is masked on every kind. On a
     * Secret every annotation value is: other tools keep such a copy too (kapp's `kapp.k14s.io/original`), and a list of
     * the known ones would show the copy of a tool nobody listed.
     */
    fun policyFor(kind: GroupKind): MaskingPolicy = MaskingPolicy(
        maskedFields = if (kind == GroupKind.SECRET) setOf("data", "stringData") else emptySet(),
        maskedAnnotations = setOf(LAST_APPLIED),
        maskEveryAnnotation = kind == GroupKind.SECRET,
    )

    fun mask(detail: ObjectDetail): ObjectDetail {
        val policy = policyFor(detail.ref.kind)
        return detail.copy(
            annotations = detail.annotations.mapValues { (key, value) -> if (policy.hidesAnnotation(key)) MASK else value },
            content = mask(detail.content, policy),
        )
    }

    fun mask(content: FieldNode.Fields, policy: MaskingPolicy): FieldNode.Fields = FieldNode.Fields(
        content.entries.mapNotNull { field ->
            when (field.name) {
                in policy.maskedFields -> Field(field.name, maskValues(field.name, field.value))
                METADATA -> Field(field.name, maskMetadata(field.value, policy))
                else -> field
            }
        },
    )

    private fun maskMetadata(metadata: FieldNode, policy: MaskingPolicy): FieldNode {
        val fields = metadata as? FieldNode.Fields ?: return metadata
        return FieldNode.Fields(
            fields.entries.mapNotNull { field ->
                when {
                    field.name == MANAGED_FIELDS && policy.dropManagedFields -> null
                    field.name == ANNOTATIONS -> Field(field.name, maskAnnotations(field.value, policy))
                    else -> field
                }
            },
        )
    }

    private fun maskAnnotations(annotations: FieldNode, policy: MaskingPolicy): FieldNode {
        val fields = annotations as? FieldNode.Fields
            ?: return if (policy.maskEveryAnnotation && annotations != FieldNode.Null) FieldNode.Masked() else annotations
        return FieldNode.Fields(
            // A value masked already keeps its fingerprint, as in [maskValues]: masking twice (the gateway, then the edit's
            // preview) must not make an unchanged `last-applied-configuration` look changed.
            fields.entries.map {
                when {
                    it.value is FieldNode.Masked || !policy.hidesAnnotation(it.name) -> it
                    // No reveal shows it, so nothing asks for its size.
                    it.name == LAST_APPLIED -> Field(it.name, FieldNode.Masked())
                    else -> Field(it.name, FieldNode.Masked(sizeOf(ANNOTATIONS, it.value)))
                }
            },
        )
    }

    /** Keeps the keys of a Secret visible, as `kubectl describe` does, and hides every value. */
    private fun maskValues(field: String, node: FieldNode): FieldNode = when (node) {
        is FieldNode.Fields -> FieldNode.Fields(
            node.entries.map {
                if (it.value is FieldNode.Masked) it else Field(it.name, FieldNode.Masked(sizeOf(field, it.value)))
            },
        )
        is FieldNode.Masked -> node
        else -> FieldNode.Masked()
    }

    private fun sizeOf(field: String, node: FieldNode): Int? = (node as? FieldNode.Text)?.value?.let { sizeOf(field, it) }

    /**
     * The bytes the value [text] of a Secret's [field] stands for: of `data` what its base64 decodes to, of `stringData` its
     * UTF-8. A `data` value that is no base64 counts as it stands. Counted without decoding, so no copy of the value is made.
     */
    fun sizeOf(field: String, text: String): Int = sizeOf(field, text.asIterable())

    /** The same over the characters of a value that is not kept as a `String`. */
    fun sizeOf(field: String, text: Iterable<Char>): Int = (if (field == DATA) base64Size(text) else null) ?: utf8Size(text)

    private fun base64Size(text: Iterable<Char>): Int? {
        var digits = 0
        var padding = 0
        for (c in text) {
            when {
                c == '\n' || c == '\r' || c == ' ' -> Unit
                c == '=' -> padding++
                padding > 0 || !(c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '+' || c == '/') -> return null
                else -> digits++
            }
        }
        if (padding > 2 || (digits + padding) % BASE64_GROUP != 0) return null
        return (digits + padding) / BASE64_GROUP * BASE64_BYTES - padding
    }

    /** Two halves of a pair count two bytes each, which makes the four of the character they stand for. */
    private fun utf8Size(text: Iterable<Char>): Int = text.sumOf { c ->
        when {
            c.code < 0x80 -> 1
            c.code < 0x800 || c.isSurrogate() -> 2
            else -> 3
        }.toInt()
    }

    const val MASK: String = "***"
    private const val DATA = "data"
    private const val BASE64_GROUP = 4
    private const val BASE64_BYTES = 3
    private const val METADATA = "metadata"
    private const val MANAGED_FIELDS = "managedFields"
    private const val ANNOTATIONS = "annotations"
}
