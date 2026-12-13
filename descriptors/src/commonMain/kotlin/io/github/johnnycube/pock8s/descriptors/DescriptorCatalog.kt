package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The identity of an action for approval. An approval is keyed by the SHA-256 of what the action does,
 * not by its name, so editing the call, the target or the body of an approved action needs a new approval,
 * and renaming it does not grant one.
 */
object ActionFingerprint {
    /**
     * Canonical JSON of the match, the call, the target and the body template: keys sorted by code point,
     * no whitespace, strings escaped as JSON. The same action always gives the same text.
     */
    fun canonical(descriptor: ResourceDescriptor, action: ActionSpec): String {
        val target = action.target
        val document = JsonObject(
            mapOf(
                "body" to (action.body ?: JsonNull),
                "call" to JsonObject(
                    mapOf(
                        "subresource" to JsonPrimitive(action.call.subresource),
                        "type" to JsonPrimitive(action.call.patchType?.name),
                        "verb" to JsonPrimitive(action.call.verb.name),
                    ),
                ),
                "match" to groupKind(descriptor.match),
                "target" to if (target == null) {
                    JsonNull
                } else {
                    JsonObject(groupKind(target.groupKind) + ("version" to JsonPrimitive(target.version)))
                },
            ),
        )
        return sorted(document).toString()
    }

    /** Lower case hex. */
    fun sha256(descriptor: ResourceDescriptor, action: ActionSpec, sha256: Sha256): String =
        sha256.digest(canonical(descriptor, action).encodeToByteArray())
            .joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }

    private fun groupKind(groupKind: GroupKind) =
        JsonObject(mapOf("group" to JsonPrimitive(groupKind.group), "kind" to JsonPrimitive(groupKind.kind)))

    private fun sorted(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.entries.sortedBy { it.key }.associate { it.key to sorted(it.value) })
        is JsonArray -> JsonArray(element.map(::sorted))
        else -> element
    }
}

/** The descriptor in force for one kind. [overrides] is the built-in descriptor a user descriptor replaces. */
data class CatalogEntry(val descriptor: ResourceDescriptor, val overrides: ResourceDescriptor? = null) {
    /** Shown as a badge: the built-in comfort, actions included, is off for this kind. */
    val overridesBuiltIn: Boolean get() = overrides != null
}

/**
 * Applies the precedence user over built-in over generic view, and makes every override visible. A
 * second descriptor of the same origin for the same kind is not applied; it is listed in [conflicts].
 */
class DescriptorCatalog(builtIn: List<ResourceDescriptor>, user: List<ResourceDescriptor>) {
    private val byKind: Map<GroupKind, CatalogEntry>

    val conflicts: List<ResourceDescriptor>

    init {
        require(builtIn.all { it.origin == DescriptorOrigin.BUILT_IN }) { "Built-in descriptors must come from a built-in pack" }
        require(user.all { it.origin == DescriptorOrigin.USER }) { "User descriptors must be loaded as USER" }
        val conflicting = mutableListOf<ResourceDescriptor>()
        fun firstPerKind(descriptors: List<ResourceDescriptor>): Map<GroupKind, ResourceDescriptor> {
            val first = LinkedHashMap<GroupKind, ResourceDescriptor>()
            descriptors.forEach { if (it.match in first) conflicting += it else first[it.match] = it }
            return first
        }
        val builtInByKind = firstPerKind(builtIn)
        val userByKind = firstPerKind(user)
        byKind = builtInByKind.mapValues { CatalogEntry(it.value) } +
            userByKind.mapValues { (kind, descriptor) -> CatalogEntry(descriptor, overrides = builtInByKind[kind]) }
        conflicts = conflicting
    }

    val entries: List<CatalogEntry> get() = byKind.values.toList()

    fun forKind(kind: GroupKind): CatalogEntry? = byKind[kind]
}
