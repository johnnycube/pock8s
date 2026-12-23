package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Turns the words of an object into the references of a relation (0.5 design, section 4). The object never chooses a
 * kind: its `kind` and `apiVersion` only pick one of the kinds the descriptor declares, and a word that names none is
 * [RelationRef.NotAllowed]. A name or namespace that is not one of Kubernetes' names is [RelationRef.Unreadable], so no
 * text of the cluster reaches a request as anything but a checked name.
 */
internal object RelationRefs {
    /**
     * An object reference: `kind`, `name`, optional `namespace` (else the object's own), and `apiVersion` or `group` (as
     * cert-manager's `issuerRef` names an issuer's group). Without either, the kind's name alone picks among [kinds].
     * Without a `kind` (or with an empty one, which cert-manager reads the same way), the reference is of [defaultKind]:
     * its kind's name, in the group the reference names, else in the default's own group; with a default, an empty group
     * is the default's group too, as cert-manager reads an empty `issuerRef.group`. Without a default such a reference
     * is unreadable.
     */
    fun reference(entry: JsonElement, kinds: List<GroupKind>, ownNamespace: String?, defaultKind: GroupKind? = null): RelationRef {
        val json = entry as? JsonObject ?: return RelationRef.Unreadable
        val name = json.text("name") ?: return RelationRef.Unreadable
        val named = json.text("apiVersion")?.let { apiVersion -> if ('/' in apiVersion) apiVersion.substringBefore('/') else "" }
            ?: json.text("group")
        val written = json.text("kind")?.takeIf { it.isNotEmpty() }
        val kind = written ?: defaultKind?.kind ?: return RelationRef.Unreadable
        val group = if (defaultKind != null && (written == null || named == "")) named?.ifEmpty { null } ?: defaultKind.group else named
        val namespace = json.text("namespace") ?: ownNamespace
        return target(kinds, group, kind, namespace, name)
    }

    /**
     * A bare name, such as a Certificate's `spec.secretName`: an object of [kind] in [ownNamespace]. The [suffix] is added
     * to a name read, never to an empty one, and the whole is checked as one object name. A whole number that is not
     * negative is read as the name its digits spell, as Cilium names an identity by its number and an endpoint's
     * `status.identity.id` holds that number; any other number is unreadable.
     */
    fun byName(entry: JsonElement, kind: GroupKind, ownNamespace: String?, suffix: String = ""): RelationRef {
        val primitive = entry as? JsonPrimitive ?: return RelationRef.Unreadable
        val name = when {
            primitive.isString -> primitive.content
            primitive !is JsonNull && WHOLE_NUMBER.matches(primitive.content) -> primitive.content
            else -> return RelationRef.Unreadable
        }
        if (name.isEmpty()) return RelationRef.Unreadable
        return target(listOf(kind), kind.group, kind.kind, ownNamespace, name + suffix)
    }

    /**
     * A Flux inventory entry: `id` is `<namespace>_<name>_<group>_<kind>` as cli-utils writes it, the namespace empty for a
     * cluster-wide object, the group empty for the core group, a colon of the name written `__`
     * (`_system__controller__foo_rbac.authorization.k8s.io_ClusterRole`). Read as cli-utils reads it: the namespace up
     * to the first `_`, the kind after the last, the group before that, and the name between, its `__` back to `:`; a
     * name that still holds a `_` is not an id.
     */
    fun inventory(entry: JsonElement, kinds: List<GroupKind>): RelationRef {
        var id = (entry as? JsonObject)?.text("id") ?: return RelationRef.Unreadable
        val first = id.indexOf('_').takeIf { it >= 0 } ?: return RelationRef.Unreadable
        val namespace = id.substring(0, first)
        id = id.substring(first + 1)
        val last = id.lastIndexOf('_').takeIf { it >= 0 } ?: return RelationRef.Unreadable
        val kind = id.substring(last + 1)
        id = id.substring(0, last)
        val beforeGroup = id.lastIndexOf('_').takeIf { it >= 0 } ?: return RelationRef.Unreadable
        val group = id.substring(beforeGroup + 1)
        val name = id.substring(0, beforeGroup).replace("__", ":")
        if ('_' in name || kind.isEmpty()) return RelationRef.Unreadable
        return target(kinds, group, kind, namespace.ifEmpty { null }, name)
    }

    private fun target(kinds: List<GroupKind>, group: String?, kind: String, namespace: String?, name: String): RelationRef {
        val candidates = kinds.filter { it.kind == kind && (group == null || it.group == GroupKind.normaliseGroup(group)) }
        if (candidates.isEmpty()) {
            val word = if (group.isNullOrEmpty()) kind else "$kind.$group"
            return RelationRef.NotAllowed(word.take(RelationRef.MAX_KIND_TEXT))
        }
        // Without an `apiVersion`, a kind name two declared groups share is not this relation's to guess.
        val chosen = candidates.singleOrNull() ?: return RelationRef.Unreadable
        if (!OBJECT_NAME.matches(name)) return RelationRef.Unreadable
        if (namespace != null && !NAMESPACE.matches(namespace)) return RelationRef.Unreadable
        return RelationRef.Target(chosen, namespace, name)
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /**
     * Object names as Kubernetes allows them across kinds (DNS subdomains, and the colons of RBAC names), at most 253
     * characters: never a comma, `=` or `/`, so a name can stand in a field selector or a path as it is.
     */
    val OBJECT_NAME: Regex = Regex("^[A-Za-z0-9]([A-Za-z0-9._:-]{0,251}[A-Za-z0-9])?$")

    /** A whole number of at most 19 digits without a sign or leading zero, as JSON writes Cilium's identity numbers. */
    private val WHOLE_NUMBER: Regex = Regex("^(0|[1-9][0-9]{0,18})$")

    /** A DNS label, as every namespace is. */
    val NAMESPACE: Regex = Regex("^[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?$")
}
