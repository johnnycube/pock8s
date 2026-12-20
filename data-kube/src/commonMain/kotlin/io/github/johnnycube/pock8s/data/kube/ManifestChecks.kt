package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SealedEntry
import io.github.johnnycube.pock8s.domain.model.SealedOwner
import io.github.johnnycube.pock8s.domain.model.SealedValues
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
    /** The tokens of the text's seal that stand where their values were sealed, in this object (A6). */
    val sealed: List<SealedEntry> = emptyList(),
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
        "managedFields",
        "uid",
        "resourceVersion",
        "generation",
        "creationTimestamp",
        "deletionTimestamp",
        "deletionGracePeriodSeconds",
        "selfLink",
    )

    private val CRD = GroupKind.CUSTOM_RESOURCE_DEFINITION
    private const val PATCH = "patch"

    /**
     * The seal a text is read with (A6): its values, and the domain's factory, through which alone a value is read here, to
     * check it. [used] keeps each token to one place in the whole text; [owners] are the Secrets the text holds now.
     */
    class Seal(val sealed: SealedValues, val factory: EditFactory, val owners: Set<SealedOwner> = emptySet()) {
        val used: MutableSet<Int> = mutableSetOf()

        override fun toString(): String = "Seal"
    }

    fun check(
        objects: List<ManifestObject>,
        catalog: KindCatalog,
        defaultNamespace: String?,
        sealed: SealedValues? = null,
        factory: EditFactory? = null,
    ): List<CheckedObject> {
        val seen = HashMap<Triple<GroupKind, String?, String>, Int>()
        // Which of the Secrets with the same namespace and name each one is, as sealing counted them (A6 review, item 7).
        val counted = HashMap<Triple<String, String?, String?>, Int>()
        val owners = objects.map { source ->
            (source.element as? JsonObject)?.takeIf(SecretSealing::isSecret)?.let { secret ->
                val key = SecretSealing.ownerKey(secret)
                val occurrence = counted[key] ?: 0
                counted[key] = occurrence + 1
                SealedOwner(key.first, key.second, key.third, occurrence)
            }
        }
        val seal = if (sealed != null && factory != null) Seal(sealed, factory, owners.filterNotNullTo(HashSet())) else null
        return objects.mapIndexed { index, source ->
            val owner = owners[index]
            val checked = one(source, objects, catalog, defaultNamespace, seal, owner)
            val target = checked.target ?: return@mapIndexed checked
            val key = Triple(target.kind, target.namespace, target.name)
            val first = seen[key]
            if (first == null) {
                seen[key] = index
                checked
            } else {
                val duplicate = ManifestTexts.problem(Kind.DUPLICATE_OBJECT, source, document = first)
                CheckedObject(
                    source,
                    checked.apiVersion,
                    checked.type,
                    target,
                    checked.namespaceFromDefault,
                    listOf(duplicate) + checked.problems,
                    checked.sealed,
                )
            }
        }
    }

    private fun one(
        source: ManifestObject,
        all: List<ManifestObject>,
        catalog: KindCatalog,
        defaultNamespace: String?,
        seal: Seal?,
        owner: SealedOwner?,
    ): CheckedObject {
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
            if (metadata["name"] == null &&
                metadata["generateName"] != null
            ) {
                problem(Kind.GENERATE_NAME, GENERATE_NAME)
            } else {
                problem(Kind.IDENTITY_MISSING, NAME)
            }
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
        // A Secret's value written in the text, not sealed at entry (A6): typed, or pasted into the editor.
        if (groupKind == GroupKind.SECRET) secretValues(root).forEach { problem(Kind.SECRET_VALUES, it) }
        val entries = mutableListOf<SealedEntry>()
        // The size first, counted with an early stop: an object over it is refused anyway, and the walks over every value
        // below are then never longer than the largest body, however far aliases expand it (review M1).
        if (bodySize(root, (effective.takeIf { fromDefault }?.length ?: 0) + RESOURCE_VERSION_ROOM) > ManifestTexts.MAX_BODY_BYTES) {
            problem(Kind.BODY_TOO_LARGE, ObjectPath.ROOT)
        } else {
            for (path in markers(root)) {
                val kind = token(root, path, groupKind, owner, seal, entries)
                if (kind == Kind.SEALED_SECRET_RENAMED) {
                    val number = checkNotNull(EditTexts.parseToken((at(root, path) as JsonPrimitive).content)).second
                    problems += ManifestTexts.problem(kind, source, path).copy(secret = checkNotNull(seal).sealed.ownerOf(number)?.name)
                } else if (kind != null) {
                    problem(kind, path)
                }
            }
            for (entry in entries) {
                SecretSealing.valueProblems(entry.path, entry.number, checkNotNull(seal).sealed, seal.factory).forEach {
                    problem(it, entry.path)
                }
            }
            unsendable(root)?.let { problem(Kind.SYNTAX, it) }
        }

        val target = name?.let { ObjectRef(groupKind, effective, it) }
        return CheckedObject(source, apiVersion, type, target, fromDefault && target != null, problems.distinct(), entries)
    }

    /**
     * What the marker at [path] is (A6): a token of [seal] where its value was sealed, in the Secret it was sealed in
     * ([owner]: the same kind as written, namespace, name and place among the same), the first time in the text, is taken
     * ([entries], no problem); one in its place in a Secret renamed or moved to another namespace, with no Secret of the
     * old name left in the text, belongs to that Secret (A6 re-review, item 4); one of [seal] elsewhere has moved;
     * anything else is a token of no seal.
     */
    private fun token(
        root: JsonObject,
        path: ObjectPath,
        kind: GroupKind,
        owner: SealedOwner?,
        seal: Seal?,
        entries: MutableList<SealedEntry>,
    ): Kind? {
        val value = (at(root, path) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val (nonce, number) = value?.let(EditTexts::parseToken) ?: return Kind.MASKED_TOKEN
        if (seal == null || nonce != seal.sealed.nonce || number >= seal.sealed.size) return Kind.MASKED_TOKEN
        val sealedIn = seal.sealed.ownerOf(number)
        if (kind != GroupKind.SECRET || seal.sealed.pathOf(number) != path || (sealedIn != null && sealedIn != owner) ||
            !seal.used.add(number)
        ) {
            val renamed = kind == GroupKind.SECRET && seal.sealed.pathOf(number) == path && owner != null && sealedIn?.name != null &&
                sealedIn !in seal.owners && (sealedIn.name != owner.name || sealedIn.namespace != owner.namespace)
            return if (renamed) Kind.SEALED_SECRET_RENAMED else Kind.SEALED_VALUE_MOVED
        }
        entries += SealedEntry(number, path)
        return null
    }

    private fun at(root: JsonElement, path: ObjectPath): JsonElement? = path.steps.fold<Step, JsonElement?>(root) { node, step ->
        when (step) {
            is Step.Key -> (node as? JsonObject)?.get(step.name)
            is Step.Index -> (node as? JsonArray)?.getOrNull(step.index)
            else -> null
        }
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
        if (annotations != null &&
            SecretMasking.LAST_APPLIED in annotations
        ) {
            add(ObjectPath.of("metadata", "annotations", SecretMasking.LAST_APPLIED))
        }
    }

    /** Every key and text that holds a masked value's marker (design 3.7); a sealed value's token is judged by [token]. */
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
     * Each value of a Secret's `data` and `stringData` written in the text: the values come in sealed at entry
     * (A6), so one here was typed. Keys stay visible, as `kubectl describe` shows them; null and the empty text hold no value.
     */
    private fun secretValues(root: JsonObject): List<ObjectPath> = buildList {
        for (field in listOf("data", "stringData")) {
            when (val values = root[field]) {
                null, JsonNull -> Unit
                // Null and the empty text hold no value; a token is the seal's to judge (markers).
                is JsonObject -> values.forEach { (key, value) ->
                    val empty = value is JsonNull || (value is JsonPrimitive && value.isString && value.content.isEmpty())
                    val token = value is JsonPrimitive && value.isString && EditTexts.MARKER in value.content
                    if (!empty && !token) add(ObjectPath.of(field, key))
                }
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
