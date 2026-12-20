package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One Kubernetes object as the descriptor engine reads it. Parse once, evaluate many times.
 *
 * The JSON tree stays inside this module, so callers need no JSON library. A core Secret keeps its
 * metadata only, without the last-applied annotation, which holds the values: whatever path a descriptor
 * evaluates, Secret contents are not there to find. That holds for a Secret anywhere in the tree too, as the
 * items of a list (A1 review, L4), though the parser refuses list kinds as well.
 */
class ObjectDocument internal constructor(json: JsonObject, listedAs: GroupKind? = null) {
    val groupKind: GroupKind? = groupKindOf(json)

    /** The version of the object's `apiVersion` (`v1` of `apps/v1`), or null without one. */
    val version: String? = (json["apiVersion"] as? JsonPrimitive)?.content?.substringAfterLast('/')

    /** Metadata only when either the object says it is a Secret or the list it came from does; nested Secrets alike. */
    internal val tree: JsonObject = if (groupKind == GroupKind.SECRET ||
        listedAs == GroupKind.SECRET
    ) {
        metadataOnly(json)
    } else {
        withoutSecrets(json) as JsonObject
    }

    private val metadata: JsonObject? get() = tree["metadata"] as? JsonObject

    val name: String? get() = (metadata?.get("name") as? JsonPrimitive)?.content

    val namespace: String? get() = (metadata?.get("namespace") as? JsonPrimitive)?.content

    companion object {
        private val json = Json { isLenient = false }

        /**
         * An object's content as the domain holds it, listed or opened as [kind]. A masked value reads as null, and a
         * tree deeper than the transport allows (256 levels) as no object at all.
         */
        internal fun of(content: FieldNode.Fields, kind: GroupKind): ObjectDocument? = try {
            ObjectDocument(FieldNodes.toJson(content, MAX_OBJECT_DEPTH), listedAs = kind)
        } catch (_: FieldNodes.TooDeep) {
            null
        }

        private const val MAX_OBJECT_DEPTH = 256

        /** Null when [text] is not one JSON object. */
        fun parse(text: String): ObjectDocument? = try {
            (json.parseToJsonElement(text) as? JsonObject)?.let(::ObjectDocument)
        } catch (_: SerializationException) {
            null
        }

        private const val LAST_APPLIED = "kubectl.kubernetes.io/last-applied-configuration"

        private fun groupKindOf(json: JsonObject): GroupKind? {
            val apiVersion = (json["apiVersion"] as? JsonPrimitive)?.content
            val kind = (json["kind"] as? JsonPrimitive)?.content
            return if (apiVersion == null || kind == null) null else GroupKind.fromApiVersion(apiVersion, kind)
        }

        /** [element] with every core Secret inside it reduced to its metadata; the same instance when it holds none. */
        private fun withoutSecrets(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> if (groupKindOf(element) == GroupKind.SECRET) {
                metadataOnly(element)
            } else {
                val children = element.mapValues { withoutSecrets(it.value) }
                if (children.all { (key, value) -> value === element[key] }) element else JsonObject(children)
            }
            is JsonArray -> {
                val items = element.map { withoutSecrets(it) }
                if (items.indices.all { items[it] === element[it] }) element else JsonArray(items)
            }
            else -> element
        }

        private fun metadataOnly(secret: JsonObject): JsonObject {
            val metadata = secret["metadata"] as? JsonObject
            val annotations = metadata?.get("annotations") as? JsonObject
            val cleanMetadata = when {
                metadata == null -> null
                annotations == null -> metadata
                else -> JsonObject(metadata + ("annotations" to JsonObject(annotations - LAST_APPLIED)))
            }
            return JsonObject(
                buildMap {
                    secret["apiVersion"]?.let { put("apiVersion", it) }
                    secret["kind"]?.let { put("kind", it) }
                    cleanMetadata?.let { put("metadata", it) }
                },
            )
        }
    }
}
