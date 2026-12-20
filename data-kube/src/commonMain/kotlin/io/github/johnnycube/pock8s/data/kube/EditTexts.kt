package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.kubekmp.yaml.YamlDecodeException
import io.github.johnnycube.kubekmp.yaml.YamlLimits
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/**
 * The text of an edit and its masked values (M4-1 design 3.3 and 3.5).
 *
 * A masked value (a Secret's `data` and `stringData` values, `last-applied-configuration` on every kind: whatever
 * [SecretMasking] hides) is written into the editor's text as a token, `⟪masked:<nonce>:<n>⟫`. `<nonce>` is random per
 * opening, so nothing the cluster wrote into an object can pass for a token; `<n>` counts the masked values of the
 * object in its order. The gateway keeps neither the values nor the nonce: the nonce is read back from the base's own
 * text, at the paths its masked tree marks, which only the gateway fills, and the values are read again from the object
 * at the base's `resourceVersion` when the edit is prepared.
 *
 * Pure: no client, no clock.
 */
internal object EditTexts {
    /** How every token starts. Nothing that holds it may reach a body: the write channel refuses one that does (S7). */
    const val MARKER: String = "⟪masked:"

    private const val END = "⟫"

    /** Random bytes of a nonce: 128 bits, 32 hex characters. */
    const val NONCE_BYTES: Int = 16

    private val TOKEN = Regex("^⟪masked:([0-9a-f]{32}):(0|[1-9][0-9]{0,8})⟫$")

    /** The limits an edited text is read with: those of a manifest, which an object as the server keeps it fits in. */
    val LIMITS: YamlLimits = YamlLimits.Manifests

    fun token(nonce: String, index: Int): String = "$MARKER$nonce:$index$END"

    /** A token's nonce and number, or null when [text] is not exactly one well-formed token. */
    fun parseToken(text: String): Pair<String, Int>? = TOKEN.matchEntire(text)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /**
     * [raw] as the domain may see it: [SecretMasking]'s policy for [kind] (`managedFields` dropped), and each masked value
     * with its fingerprint ([fingerprintOf]), so a diff can tell a kept value from a changed one without holding either.
     */
    fun masked(kind: GroupKind, raw: JsonObject, fingerprints: MaskFingerprints): FieldNode.Fields {
        val masked = SecretMasking.mask(Objects.fields(raw), SecretMasking.policyFor(kind))
        return fingerprinted(masked, raw, fingerprints) as FieldNode.Fields
    }

    private fun fingerprinted(node: FieldNode, raw: JsonElement?, fingerprints: MaskFingerprints): FieldNode = when (node) {
        is FieldNode.Masked -> FieldNode.Masked(node.length, raw?.let { fingerprints.of(fingerprintOf(it)) })
        is FieldNode.Fields -> FieldNode.Fields(
            node.entries.map { Field(it.name, fingerprinted(it.value, (raw as? JsonObject)?.get(it.name), fingerprints)) },
        )
        is FieldNode.Items -> FieldNode.Items(
            node.values.mapIndexed { index, value -> fingerprinted(value, (raw as? JsonArray)?.getOrNull(index), fingerprints) },
        )
        else -> node
    }

    /**
     * What a masked value's fingerprint is taken of: a string's characters (a Secret value as base64, the annotation's
     * text), anything else as its compact JSON. The write channel takes it the same way, so both sides agree.
     */
    fun fingerprintOf(value: JsonElement): String = if (value is JsonPrimitive && value.isString) value.content else value.toString()

    /** Every masked value of [content] with its path, in the order of the tree: the token of the n-th is number n. */
    fun maskedValues(content: FieldNode): List<Pair<ObjectPath, FieldNode.Masked>> =
        mutableListOf<Pair<ObjectPath, FieldNode.Masked>>().also { collect(content, ObjectPath.ROOT, it) }

    private fun collect(node: FieldNode, path: ObjectPath, into: MutableList<Pair<ObjectPath, FieldNode.Masked>>) {
        when (node) {
            is FieldNode.Masked -> into += path to node
            is FieldNode.Fields -> node.entries.forEach { collect(it.value, path + Step.Key(it.name), into) }
            is FieldNode.Items -> node.values.forEachIndexed { index, value -> collect(value, path + Step.Index(index), into) }
            else -> Unit
        }
    }

    /**
     * [content] as JSON, each masked value replaced by the text [token] gives for it; null when [token] has none for one,
     * so a masked value never becomes `"***"` or anything else that could be saved.
     */
    @OptIn(ExperimentalSerializationApi::class)
    fun json(content: FieldNode, token: (ObjectPath, FieldNode.Masked) -> String?): JsonElement? {
        fun convert(node: FieldNode, path: ObjectPath): JsonElement? = when (node) {
            is FieldNode.Fields -> JsonObject(
                LinkedHashMap<String, JsonElement>(node.entries.size).apply {
                    for (field in node.entries) put(field.name, convert(field.value, path + Step.Key(field.name)) ?: return null)
                },
            )
            is FieldNode.Items -> JsonArray(
                node.values.mapIndexed { index, value -> convert(value, path + Step.Index(index)) ?: return null },
            )
            is FieldNode.Text -> JsonPrimitive(node.value)
            is FieldNode.Numeric -> JsonUnquotedLiteral(node.literal)
            is FieldNode.Bool -> JsonPrimitive(node.value)
            FieldNode.Null -> JsonNull
            is FieldNode.Masked -> token(path, node)?.let(::JsonPrimitive)
        }
        return convert(content, ObjectPath.ROOT)
    }

    /** The value at [path] of [root], or null when it is absent. */
    fun at(root: JsonElement, path: ObjectPath): JsonElement? {
        var node: JsonElement = root
        for (step in path.steps) {
            node = when (step) {
                is Step.Key -> (node as? JsonObject)?.get(step.name)
                is Step.Index -> (node as? JsonArray)?.getOrNull(step.index)
                is Step.Item -> null
            } ?: return null
        }
        return node
    }

    /** [root] with the value at [path] replaced by [value]; the path must lead to a value that is there. */
    fun replaced(root: JsonElement, path: List<Step>, value: JsonElement): JsonElement {
        if (path.isEmpty()) return value
        return when (val step = path.first()) {
            is Step.Key -> {
                val fields = root as JsonObject
                JsonObject(fields.mapValues { (name, child) -> if (name == step.name) replaced(child, path.drop(1), value) else child })
            }
            is Step.Index -> {
                val items = root as JsonArray
                JsonArray(items.mapIndexed { index, child -> if (index == step.index) replaced(child, path.drop(1), value) else child })
            }
            is Step.Item -> error("an edit's token is never inside a keyed item")
        }
    }

    /** RFC 6901 pointer of [path], the key of `YamlDocument.positions`. */
    fun pointer(path: ObjectPath): String = buildString {
        for (step in path.steps) {
            append('/')
            when (step) {
                is Step.Key -> append(step.name.replace("~", "~0").replace("/", "~1"))
                is Step.Index -> append(step.index)
                is Step.Item -> Unit
            }
        }
    }

    /**
     * Whether [json], the text an opening shows, holds the token's marker anywhere but at a masked path: in a key, or
     * in a value the cluster wrote (S5).
     */
    fun holdsForeignMarker(json: JsonElement, masked: Set<ObjectPath>): Boolean {
        fun walk(node: JsonElement, path: ObjectPath): Boolean = when (node) {
            is JsonObject -> node.any { (name, value) -> MARKER in name || walk(value, path + Step.Key(name)) }
            is JsonArray -> node.withIndex().any { (index, item) -> walk(item, path + Step.Index(index)) }
            is JsonPrimitive -> node.isString && MARKER in node.content && path !in masked
        }
        return walk(json, ObjectPath.ROOT)
    }

    /** Whether [text] reads back, within the editor's limits, as [json]: else no save of it could ever be checked. */
    fun readsBack(text: String, json: JsonElement): Boolean = try {
        KubeYaml.decode(text, LIMITS) == json
    } catch (_: YamlDecodeException) {
        false
    }

    /**
     * The nonce of [base]'s opening, read from its own text at the paths its masked tree marks: the n-th masked value
     * must be exactly the token number n, under one nonce. Null when the text does not hold them so: the base was not
     * opened by this gateway, or its text was changed. A base without masked values has no nonce ([Opening.nonce] null).
     */
    fun opening(base: EditBase): Opening? {
        val masked = maskedValues(base.content)
        if (masked.isEmpty()) return Opening(null, masked)
        val text = try {
            KubeYaml.decode(base.text, LIMITS)
        } catch (_: YamlDecodeException) {
            return null
        }
        var nonce: String? = null
        masked.forEachIndexed { index, (path, _) ->
            val value = at(text, path) as? JsonPrimitive ?: return null
            if (!value.isString) return null
            val (found, number) = parseToken(value.content) ?: return null
            if (number != index || (nonce != null && found != nonce)) return null
            nonce = found
        }
        return Opening(nonce, masked)
    }
}

/**
 * The tokens of one opening: [nonce], and the path and masked value (with its fingerprint) of each token, by its
 * number. Holds no value.
 */
internal class Opening(val nonce: String?, val masked: List<Pair<ObjectPath, FieldNode.Masked>>) {
    private val numbers: Map<ObjectPath, Int> = masked.withIndex().associate { (index, entry) -> entry.first to index }

    /** The number of the token that stands at [path], or null when no masked value of the base was there. */
    fun numberAt(path: ObjectPath): Int? = numbers[path]

    /**
     * The token for a masked value of a merged tree at [path]: only one the base holds at that very path, with the same
     * fingerprint. A value from another version of the object has no token (S6).
     */
    fun tokenFor(path: ObjectPath, value: FieldNode.Masked): String? {
        val number = numberAt(path) ?: return null
        val held = masked[number].second.fingerprint ?: return null
        return if (value.fingerprint == held && nonce != null) EditTexts.token(nonce, number) else null
    }

    override fun toString(): String = "Opening(${masked.size} masked values)"
}
