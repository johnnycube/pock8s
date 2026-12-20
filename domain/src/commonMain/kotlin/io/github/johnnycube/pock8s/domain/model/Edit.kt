package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import kotlin.time.Instant

/**
 * Where a value sits in an object, for the diff, the merge and the conflict view of an edit (M4-1). Unlike [FieldPath],
 * which names a field of a schema, it names one value: an item of a list by its key fields where the list has keys
 * ([Step.Item]), else by its position ([Step.Index]).
 */
data class ObjectPath(val steps: List<Step>) {
    sealed interface Step {
        /** A field of an object or an entry of a map. */
        data class Key(val name: String) : Step

        /** The item at [index] of a list without keys. */
        data class Index(val index: Int) : Step

        /** The item of a keyed list whose key fields have these values, in the list's key order (`name: web`). */
        data class Item(val keys: List<Field>) : Step
    }

    val isRoot: Boolean get() = steps.isEmpty()

    val parent: ObjectPath? get() = if (steps.isEmpty()) null else ObjectPath(steps.dropLast(1))

    operator fun plus(step: Step): ObjectPath = ObjectPath(steps + step)

    /** Whether this path is [other] or one of its ancestors. */
    fun contains(other: ObjectPath): Boolean = other.steps.size >= steps.size && other.steps.subList(0, steps.size) == steps

    /** Whether one of the two paths contains the other: a change at one touches the value at the other. */
    fun overlaps(other: ObjectPath): Boolean = contains(other) || other.contains(this)

    /** The path of the schema field this value belongs to, without positions or keys. */
    val field: FieldPath
        get() = FieldPath(steps.map { step -> if (step is Step.Key) FieldStep.Key(step.name) else FieldStep.Item })

    /**
     * The path as people read it: `spec.template.spec.containers[web].image`, `spec.ports[0]`, and
     * `[containerPort=80, protocol=TCP]` for an item with several keys. Keys and values come from the cluster: draw it as
     * untrusted text.
     */
    val text: String
        get() = buildString {
            steps.forEach { step ->
                when (step) {
                    is Step.Key -> {
                        if (isNotEmpty()) append('.')
                        append(step.name)
                    }
                    is Step.Index -> append('[').append(step.index).append(']')
                    is Step.Item -> append('[')
                        .append(
                            if (step.keys.size == 1) {
                                scalarText(step.keys.single().value)
                            } else {
                                step.keys.joinToString(", ") { "${it.name}=${scalarText(it.value)}" }
                            },
                        )
                        .append(']')
                }
            }
        }

    override fun toString(): String = "ObjectPath($text)"

    companion object {
        val ROOT: ObjectPath = ObjectPath(emptyList())

        fun of(vararg keys: String): ObjectPath = ObjectPath(keys.map { Step.Key(it) })

        private fun scalarText(node: FieldNode): String = when (node) {
            is FieldNode.Text -> node.value
            is FieldNode.Numeric -> node.literal
            is FieldNode.Bool -> node.value.toString()
            FieldNode.Null -> "null"
            else -> "?"
        }
    }
}

/**
 * The key fields of the keyed lists of one kind, by the schema path of the list (`spec.template.spec.containers` to
 * `name`), from the object's `managedFields` and the OpenAPI document (`x-kubernetes-list-map-keys`). A list not named
 * here is atomic for the diff and the merge: one change of it is a change of the whole list.
 */
data class ListKeys(val byList: Map<FieldPath, List<String>> = emptyMap()) {
    fun at(list: FieldPath): List<String>? = byList[list]?.takeIf { it.isNotEmpty() }

    companion object {
        val NONE: ListKeys = ListKeys()
    }
}

/** One manager's claim on a field, from the object's `metadata.managedFields`. Text from the cluster. */
data class FieldOwner(
    val manager: String,
    /** `Apply` or `Update`. */
    val operation: String?,
    val time: Instant? = null,
    /** `status` or `scale` when it wrote through a subresource. */
    val subresource: String? = null,
)

/**
 * Who owns which value of an object, read from its `managedFields` at one `resourceVersion`: the values each manager
 * set, by path. An `Update` takes over the fields it changes, so the owner of a field someone just changed is who
 * changed it.
 */
data class FieldOwnership(val byPath: Map<ObjectPath, List<FieldOwner>> = emptyMap()) {
    /**
     * The owners of the value at [path]: of the value itself and of every value inside it, or, when nobody owns those,
     * of the nearest enclosing value someone owns as a whole. Each manager once per operation and subresource, in the
     * order of the object: pock8s owning a field by an `Update` and by an `Apply` is two owners, so neither hides the other.
     */
    fun ownersOf(path: ObjectPath): List<FieldOwner> {
        val within = byPath.filterKeys { path.contains(it) }.values.flatten()
        val owners = within.ifEmpty {
            generateSequence(path.parent) {
                it.parent
            }.firstNotNullOfOrNull { byPath[it]?.takeIf { owners -> owners.isNotEmpty() } }.orEmpty()
        }
        return owners.distinctBy { Triple(it.manager, it.operation, it.subresource) }
    }

    companion object {
        val NONE: FieldOwnership = FieldOwnership()
    }
}

/**
 * An object opened for editing (M4-1): what the editor starts from and what every later step compares with.
 *
 * [text] is the YAML the editor shows, without `managedFields`, with each masked value (a Secret's `data` and
 * `stringData`, `last-applied-configuration`) as a token that only the read gateway can put the value back for; [content]
 * is the same object as a masked tree with fingerprints. Neither holds a secret value. [resourceVersion] and [uid] make
 * the save a conflict if the object changed or was recreated since.
 *
 * [minimumTier] is the floor of the write: T3 once the user kept their own value over a concurrent change.
 * Only the domain raises it, when it rebases an edit ([raisedTo]). The constructor is the domain's: the
 * read gateway makes a base through the [EditFactory] the domain hands it, with no floor, and a screen cannot make one
 * at all, nor copy one without its floor. Opening the object again at the same version does not drop the floor either:
 * the domain keeps it per object and version (`EditFloors`) and applies it to every base and preview of that version.
 */
class EditBase private constructor(
    val ref: ObjectRef,
    val apiVersion: String,
    val uid: String,
    val resourceVersion: String,
    val text: String,
    val content: FieldNode.Fields,
    val ownership: FieldOwnership = FieldOwnership.NONE,
    val listKeys: ListKeys = ListKeys.NONE,
    /** Whether the kind has a `status` subresource: then an edit's status is ignored, and the diff leaves it out. */
    val statusSubresource: Boolean = false,
    /** The object was cut when it was read: saving it would write the cut. It cannot be edited. */
    val truncated: Boolean = false,
) {
    var minimumTier: RiskTier = RiskTier.T0_READ
        private set

    /** This base with its floor raised to at least [tier]. */
    internal fun raisedTo(tier: RiskTier): EditBase = EditBase(
        ref, apiVersion, uid, resourceVersion, text, content, ownership, listKeys, statusSubresource, truncated,
    ).also { it.minimumTier = maxOf(minimumTier, tier) }

    override fun toString(): String = "EditBase(${ref.label} at $resourceVersion, ${text.length} chars, floor $minimumTier)"

    // A private constructor and an internal factory, not an internal constructor: a type alias reaches an internal
    // constructor from another module without a diagnostic (review of 9 December 2026); it does not reach this one.
    internal companion object {
        fun of(
            ref: ObjectRef,
            apiVersion: String,
            uid: String,
            resourceVersion: String,
            text: String,
            content: FieldNode.Fields,
            ownership: FieldOwnership = FieldOwnership.NONE,
            listKeys: ListKeys = ListKeys.NONE,
            statusSubresource: Boolean = false,
            truncated: Boolean = false,
        ): EditBase = EditBase(ref, apiVersion, uid, resourceVersion, text, content, ownership, listKeys, statusSubresource, truncated)
    }
}

/**
 * An edit checked by the read gateway and ready for its dry run: [body] is the canonical JSON the dry run sends, the
 * permit binds and the write channel compares byte for byte; [content] the same object as a masked tree, for the diff.
 * [hints] are the schema's advice (an unknown field, a value of another type); the server's strict dry run decides.
 *
 * The body carries a Secret's values put back from the object at the base's `resourceVersion`: it is internal to the
 * domain, which hands it on only inside the request of the dry run and the save, stays out of [toString] and is never
 * logged. Only the read gateway makes a prepared edit, through the [EditFactory] the domain hands it, so the body and
 * the tree the diff shows come from the same text; a screen can neither make one nor read its body.
 */
class PreparedEdit private constructor(
    val base: EditBase,
    internal val body: String,
    val content: FieldNode.Fields,
    val hints: List<EditProblem> = emptyList(),
) {
    override fun toString(): String = "PreparedEdit(${base.ref.label}, ${body.length} chars, ${hints.size} hints)"

    internal companion object {
        fun of(base: EditBase, body: String, content: FieldNode.Fields, hints: List<EditProblem> = emptyList()): PreparedEdit =
            PreparedEdit(base, body, content, hints)
    }
}

/** What checking an edited text before its dry run gave. */
sealed interface EditPreparation {
    class Ready(val edit: PreparedEdit) : EditPreparation {
        override fun toString(): String = "Ready($edit)"
    }

    /** The text says the same as the base: nothing to save. */
    data object Unchanged : EditPreparation

    /** The text cannot be saved as it stands: each problem with its place. Nothing was sent. */
    data class Invalid(val problems: List<EditProblem>) : EditPreparation

    /** Reading what the save needs failed, for example the object changed since it was opened (a stale conflict). */
    data class Failed(val failure: KubeFailure) : EditPreparation
}

/**
 * One problem of an edited text, with its line and column where it has one. Never quotes the text: it may hold what the
 * user typed into a Secret.
 */
data class EditProblem(val kind: Kind, val line: Int? = null, val column: Int? = null, val path: String? = null) {
    enum class Kind(val blocking: Boolean = true) {
        /** Not YAML, or not one document holding one object. */
        SYNTAX,
        DUPLICATE_KEY,

        /** `apiVersion`, `kind`, the name or the namespace differ from the object's: that is no edit. */
        IDENTITY_CHANGED,

        /**
         * `metadata.resourceVersion` or `metadata.uid` is missing or not the object's as it was opened. Both make the save
         * a conflict when the object changed or was recreated since; without them it would overwrite either silently.
         */
        VERSION_CHANGED,
        MANAGED_FIELDS,

        /** A masked value's token was moved, copied or broken. */
        TOKEN_MISPLACED,

        /** A value was typed where a masked one was, or `stringData` was used: setting a Secret value comes later. */
        MASKED_VALUE_SET,

        /** The schema does not know the field; the server's strict dry run decides. */
        UNKNOWN_FIELD(blocking = false),

        /** The schema expects another type; the server's dry run decides. */
        TYPE_MISMATCH(blocking = false),
    }
}

/**
 * How the read gateway makes an [EditBase] and a [PreparedEdit] (M4-1 review L1, L2), and a manifest's documents and
 * [PreparedManifest] (M4-8). Their constructors are private to
 * the domain, and the domain hands this factory to the session's [io.github.johnnycube.pock8s.domain.port.EditPort]
 * with each call that returns one. No other code gets a factory: the constructor is private, and [forTests] needs the
 * domain's internal marker, which only the test fixtures opt into. So a screen cannot make a base without the floor
 * the domain set, nor an edit whose body differs from the tree its diff shows.
 */
class EditFactory private constructor() {
    fun base(
        ref: ObjectRef,
        apiVersion: String,
        uid: String,
        resourceVersion: String,
        text: String,
        content: FieldNode.Fields,
        ownership: FieldOwnership = FieldOwnership.NONE,
        listKeys: ListKeys = ListKeys.NONE,
        statusSubresource: Boolean = false,
        truncated: Boolean = false,
    ): EditBase = EditBase.of(ref, apiVersion, uid, resourceVersion, text, content, ownership, listKeys, statusSubresource, truncated)

    fun prepared(base: EditBase, body: String, content: FieldNode.Fields, hints: List<EditProblem> = emptyList()): PreparedEdit =
        PreparedEdit.of(base, body, content, hints)

    /** One document of a manifest as the gateway read it (M4-8). */
    fun manifestDocument(
        text: String,
        defaultNamespace: String?,
        index: Int,
        lines: IntRange,
        apiVersion: String?,
        target: ObjectRef?,
        namespaceFromDefault: Boolean,
        problems: List<ManifestProblem> = emptyList(),
        namespaceDocument: Int? = null,
        sealed: SealedValues? = null,
        sealedValues: List<SealedEntry> = emptyList(),
    ): ManifestDocument =
        ManifestDocument.of(
            text, defaultNamespace, index, lines, apiVersion, target, namespaceFromDefault, problems, namespaceDocument, sealed,
            sealedValues,
        )

    /**
     * The value of token [number] of [sealed], for the gateway to check it (base64, a placeholder) and to put it back into
     * a document's body in its prepare (M4-8 A6), or null once the values were dropped, after a lock, or for a number
     * the seal does not hold. Only the domain hands the gateway this factory, in the call.
     */
    fun unseal(sealed: SealedValues, number: Int): UnsealedValue? = sealed.value(number)

    /** A manifest's text as the gateway read it (M4-8). */
    fun manifestReading(
        text: String,
        defaultNamespace: String?,
        documents: List<ManifestDocument>,
        problems: List<ManifestProblem> = emptyList(),
    ): ManifestReading = ManifestReading.of(text, defaultNamespace, documents, problems)

    /**
     * One document of a manifest prepared for its dry run (M4-8): [body] its canonical JSON, [content] the same object as
     * a masked tree, [live] the object as the gateway read it right before, or null when there is none.
     */
    fun manifest(
        document: ManifestDocument,
        apiVersion: String,
        ref: ObjectRef,
        live: EditBase?,
        body: String,
        content: FieldNode.Fields,
        listKeys: ListKeys = ListKeys.NONE,
        statusSubresource: Boolean = false,
        hints: List<ManifestProblem> = emptyList(),
    ): PreparedManifest = PreparedManifest.of(document, apiVersion, ref, live, body, content, listKeys, statusSubresource, hints)

    override fun toString(): String = "EditFactory"

    companion object {
        /** The domain's factory, which its use cases hand to the gateway. */
        internal fun create(): EditFactory = EditFactory()

        /** A factory for a test's fake gateway. */
        @SecondWriteAuthority
        fun forTests(): EditFactory = EditFactory()
    }
}
