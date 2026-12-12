package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One object of a manifest checked against the cluster's discovery (M4-8 design 3.2 to 3.7): what it applies to and what
 * keeps it from being applied. [type] is the served resource of its `apiVersion` and kind; [namespace] the one the apply
 * uses, the default where the manifest names none.
 */
internal class CheckedObject(
    val source: ManifestObject,
    val apiVersion: String?,
    val type: ResourceType?,
    val target: ObjectRef?,
    val namespaceFromDefault: Boolean,
    val problems: List<ManifestProblem>,
) {
    val ready: Boolean get() = target != null && apiVersion != null && type != null && problems.none { it.kind.blocking }

    override fun toString(): String = "CheckedObject(${target?.label}, ${problems.size} problems)"
}

/**
 * The local checks of a manifest's objects, in the order a person fixes them: the object and its identity, the kind on the
 * cluster, the namespace, the same object twice, then what the apply may not carry. Every problem names a line, a column
 * and a field, never a value: the text may hold a Secret's values.
 */
internal object ManifestChecks {
    /** The fields only the server writes (design 3.6), which a copy of `kubectl get -o yaml` carries. */
    val SERVER_METADATA: List<String> = listOf(
        "managedFields", "uid", "resourceVersion", "generation", "creationTimestamp", "deletionTimestamp",
        "deletionGracePeriodSeconds", "selfLink",
    )

    private val CRD = GroupKind.CUSTOM_RESOURCE_DEFINITION
    private const val PATCH = "patch"

    fun check(objects: List<ManifestObject>, catalog: KindCatalog, defaultNamespace: String?): List<CheckedObject> {
        val seen = HashMap<Triple<GroupKind, String?, String>, Int>()
        return objects.mapIndexed { index, source ->
            val checked = one(source, objects, catalog, defaultNamespace)
            val target = checked.target ?: return@mapIndexed checked
            val key = Triple(target.kind, target.namespace, target.name)
            val first = seen[key]
            if (first == null) {
                seen[key] = index
                checked
            } else {
                val duplicate = ManifestTexts.problem(Kind.DUPLICATE_OBJECT, source, document = first)
                CheckedObject(source, checked.apiVersion, checked.type, target, checked.namespaceFromDefault, listOf(duplicate) + checked.problems)
            }
        }
    }

    private fun one(source: ManifestObject, all: List<ManifestObject>, catalog: KindCatalog, defaultNamespace: String?): CheckedObject {
        fun refused(vararg problems: ManifestProblem) = CheckedObject(source, null, null, null, false, problems.toList())
        val root = source.element as? JsonObject ?: return refused(ManifestTexts.problem(Kind.NOT_AN_OBJECT, source))
        val problems = mutableListOf<ManifestProblem>()
        fun problem(kind: Kind, path: ObjectPath, document: Int? = null) {
            problems += ManifestTexts.problem(kind, source, path, document)
        }

        val apiVersion = ManifestTexts.text(root["apiVersion"])?.takeIf(::wellFormed)
        val kind = ManifestTexts.text(root["kind"])?.takeIf(::wellFormed)
        val metadata = root["metadata"] as? JsonObject
        val name = ManifestTexts.text(metadata?.get("name"))?.takeIf(::wellFormed)
        if (apiVersion == null) problem(Kind.IDENTITY_MISSING, API_VERSION)
        if (kind == null) problem(Kind.IDENTITY_MISSING, KIND)
        if (metadata == null) {
            problem(Kind.IDENTITY_MISSING, METADATA)
        } else if (name == null) {
            // Server-side apply needs a name; a generated one would be a create of its own (design 3.5).
            if (metadata["name"] == null && metadata["generateName"] != null) problem(Kind.GENERATE_NAME, GENERATE_NAME) else problem(Kind.IDENTITY_MISSING, NAME)
        }
        val written = metadata?.get("namespace")
        val namespace = written?.let { ManifestTexts.text(it)?.takeIf(::wellFormed) }
        if (written != null && namespace == null) problem(Kind.IDENTITY_MISSING, NAMESPACE)

        if (apiVersion == null || kind == null) return refused(*problems.toTypedArray())
        val groupKind = GroupKind.fromApiVersion(apiVersion, kind)
        // The kind exactly as discovery serves it at the manifest's own version: sent as written (design 3.3).
        val type = catalog.types.firstOrNull { it.gvk.apiVersion == apiVersion && it.gvk.kind == kind }
        when {
            source.inList && apiVersion == "v1" && kind == "List" -> problem(Kind.NESTED_LIST, KIND)
            type == null && kind.endsWith("List") -> problem(Kind.LIST_KIND, KIND)
            type == null -> problem(Kind.UNKNOWN_KIND, KIND, document = definedBy(all, apiVersion, kind))
            PATCH !in type.verbs -> problem(Kind.NOT_APPLICABLE, KIND)
        }

        // Namespace (design 3.4): the manifest's wins; none takes the default; a cluster-scoped kind takes none.
        var fromDefault = false
        val effective = when {
            type == null -> namespace ?: defaultNamespace.also { fromDefault = it != null }
            !type.namespaced -> {
                if (written != null) problem(Kind.NAMESPACE_NOT_ALLOWED, NAMESPACE)
                null
            }
            written != null -> namespace
            defaultNamespace != null -> defaultNamespace.also { fromDefault = true }
            else -> {
                problem(Kind.NAMESPACE_MISSING, METADATA)
                null
            }
        }

        serverFields(root).forEach { problem(Kind.SERVER_FIELD, it) }
        if (groupKind == GroupKind.SECRET) secretValues(root).forEach { problem(Kind.SECRET_VALUES, it) }
        // The size first, counted with an early stop: an object over it is refused anyway, and the walks over every value
        // below are then never longer than the largest body, however far aliases expand it (review M1).
        if (bodySize(root, (effective.takeIf { fromDefault }?.length ?: 0) + RESOURCE_VERSION_ROOM) > ManifestTexts.MAX_BODY_BYTES) {
            problem(Kind.BODY_TOO_LARGE, ObjectPath.ROOT)
        } else {
            markers(root).forEach { problem(Kind.MASKED_TOKEN, it) }
            unsendable(root)?.let { problem(Kind.SYNTAX, it) }
        }

        val target = name?.let { ObjectRef(groupKind, effective, it) }
        return CheckedObject(source, apiVersion, type, target, fromDefault && target != null, problems.distinct())
    }

    /** Text the guard takes as a name: not blank, no space around it. The dry run validates the rest (design 3.5). */
    private fun wellFormed(text: String): Boolean = text.isNotBlank() && text.trim() == text

    /**
     * The document of the text that defines [kind] in [apiVersion]: a CustomResourceDefinition whose group, kind and one
     * of its versions match. The message then says to apply that one first.
     */
    private fun definedBy(all: List<ManifestObject>, apiVersion: String, kind: String): Int? {
        val group = apiVersion.substringBefore('/', "")
        val version = apiVersion.substringAfter('/')
        return all.indexOfFirst { candidate ->
            val crd = candidate.element as? JsonObject ?: return@indexOfFirst false
            val written = ManifestTexts.text(crd["apiVersion"]) ?: return@indexOfFirst false
            if (GroupKind.fromApiVersion(written, ManifestTexts.text(crd["kind"]).orEmpty()) != CRD) return@indexOfFirst false
            val spec = crd["spec"] as? JsonObject ?: return@indexOfFirst false
            val names = spec["names"] as? JsonObject
            ManifestTexts.text(spec["group"]) == group && ManifestTexts.text(names?.get("kind")) == kind &&
                (spec["versions"] as? JsonArray).orEmpty().any { ManifestTexts.text((it as? JsonObject)?.get("name")) == version }
        }.takeIf { it >= 0 }
    }

    /** The paths of the server's fields in [root] (design 3.6). */
    fun serverFields(root: JsonObject): List<ObjectPath> = buildList {
        if ("status" in root) add(ObjectPath.of("status"))
        val metadata = root["metadata"] as? JsonObject ?: return@buildList
        SERVER_METADATA.filter { it in metadata }.forEach { add(ObjectPath.of("metadata", it)) }
        val annotations = metadata["annotations"] as? JsonObject
        if (annotations != null && SecretMasking.LAST_APPLIED in annotations) add(ObjectPath.of("metadata", "annotations", SecretMasking.LAST_APPLIED))
    }

    /** Every key and text that holds a masked value's marker: no import seals values before step A6 (design 3.7). */
    private fun markers(root: JsonElement): List<ObjectPath> = buildList {
        fun walk(node: JsonElement, path: ObjectPath) {
            when (node) {
                is JsonObject -> node.forEach { (name, value) ->
                    val at = path + Step.Key(name)
                    if (EditTexts.MARKER in name) add(at) else walk(value, at)
                }
                is JsonArray -> node.forEachIndexed { index, value -> walk(value, path + Step.Index(index)) }
                is JsonPrimitive -> if (node.isString && EditTexts.MARKER in node.content) add(path)
            }
        }
        walk(root, ObjectPath.ROOT)
    }

    /**
     * Each value of a Secret's `data` and `stringData`: refused until step A6 seals them at entry. Keys stay
     * visible, as `kubectl describe` shows them; an empty map or null holds no value.
     */
    private fun secretValues(root: JsonObject): List<ObjectPath> = buildList {
        for (field in listOf("data", "stringData")) {
            when (val values = root[field]) {
                null, JsonNull -> Unit
                is JsonObject -> values.keys.forEach { add(ObjectPath.of(field, it)) }
                else -> add(ObjectPath.of(field))
            }
        }
    }

    /** The first key or text that UTF-8 cannot carry (a lone surrogate from a `"\ud800"` escape), or null. */
    private fun unsendable(root: JsonElement): ObjectPath? {
        fun broken(text: String): Boolean {
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                    i += 2
                    continue
                }
                if (c.isSurrogate()) return true
                i++
            }
            return false
        }
        fun walk(node: JsonElement, path: ObjectPath): ObjectPath? = when (node) {
            is JsonObject -> node.entries.firstNotNullOfOrNull { (name, value) ->
                val at = path + Step.Key(name)
                if (broken(name)) at else walk(value, at)
            }
            is JsonArray -> node.withIndex().firstNotNullOfOrNull { (index, value) -> walk(value, path + Step.Index(index)) }
            is JsonPrimitive -> if (node.isString && broken(node.content)) path else null
        }
        return walk(root, ObjectPath.ROOT)
    }

    /**
     * The size in bytes of [root]'s compact JSON plus [extra], counted without writing it and given up past [limit]
     * (then any number above it): an alias repeated a hundred thousand times is a few bytes of text and could be a hundred
     * megabytes of body.
     */
    fun bodySize(root: JsonElement, extra: Int = 0, limit: Int = ManifestTexts.MAX_BODY_BYTES): Int {
        var size = extra
        fun string(text: String) {
            size += 2
            for (c in text) {
                if (size > limit) return
                size += when {
                    c == '"' || c == '\\' -> 2
                    c.code < 0x20 -> 6
                    c.code < 0x80 -> 1
                    c.code < 0x800 -> 2
                    c.isSurrogate() -> 2
                    else -> 3
                }
            }
        }
        fun walk(node: JsonElement) {
            if (size > limit) return
            when (node) {
                is JsonObject -> {
                    size += 2 + node.size + maxOf(0, node.size - 1)
                    for ((name, value) in node) {
                        string(name)
                        walk(value)
                        if (size > limit) return
                    }
                }
                is JsonArray -> {
                    size += 2 + maxOf(0, node.size - 1)
                    for (value in node) {
                        walk(value)
                        if (size > limit) return
                    }
                }
                is JsonPrimitive -> if (node.isString) string(node.content) else size += node.content.length
            }
        }
        walk(root)
        return size
    }

    private val API_VERSION = ObjectPath.of("apiVersion")
    private val KIND = ObjectPath.of("kind")
    private val METADATA = ObjectPath.of("metadata")
    private val NAME = ObjectPath.of("metadata", "name")
    private val GENERATE_NAME = ObjectPath.of("metadata", "generateName")
    private val NAMESPACE = ObjectPath.of("metadata", "namespace")

    /** Room for `"namespace":"…"` and `"resourceVersion":"…"`, which the body adds. */
    private const val RESOURCE_VERSION_ROOM = 64
}
