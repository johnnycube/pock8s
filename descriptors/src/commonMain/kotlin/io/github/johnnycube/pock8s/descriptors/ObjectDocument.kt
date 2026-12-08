package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One Kubernetes object as the descriptor engine reads it. Parse once, evaluate many times.
 *
 * The JSON tree stays inside this module, so callers need no JSON library. A core Secret keeps its
 * metadata only, without the last-applied annotation, which holds the values: whatever path a descriptor
 * evaluates, Secret contents are not there to find.
 */
class ObjectDocument internal constructor(json: JsonObject) {
    val groupKind: GroupKind? = run {
        val apiVersion = (json["apiVersion"] as? JsonPrimitive)?.content
        val kind = (json["kind"] as? JsonPrimitive)?.content
        if (apiVersion == null || kind == null) null else GroupKind.fromApiVersion(apiVersion, kind)
    }

    internal val tree: JsonObject = if (groupKind == GroupKind.SECRET) metadataOnly(json) else json

    private val metadata: JsonObject? get() = tree["metadata"] as? JsonObject

    val name: String? get() = (metadata?.get("name") as? JsonPrimitive)?.content

    val namespace: String? get() = (metadata?.get("namespace") as? JsonPrimitive)?.content

    companion object {
        private val json = Json { isLenient = false }

        /** Null when [text] is not one JSON object. */
        fun parse(text: String): ObjectDocument? = try {
            (json.parseToJsonElement(text) as? JsonObject)?.let(::ObjectDocument)
        } catch (_: SerializationException) {
            null
        }

        private const val LAST_APPLIED = "kubectl.kubernetes.io/last-applied-configuration"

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
