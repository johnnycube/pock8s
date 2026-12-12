package io.github.johnnycube.pock8s.domain.model

/**
 * One problem of a manifest's text (M4-8 design, section 3), with its line and column in the whole text where it has one.
 * Never quotes a value: a manifest may carry a Secret's values. [path] names a field (`metadata.uid`) by the keys of the
 * text, so it is text of the manifest too: the gateway writes a control, bidi, zero-width or lone surrogate character of a
 * key as `\uXXXX`, cuts a key longer than 128 characters, and names a key that holds a masked value's marker by the
 * mapping it stands in; a screen still shows it as untrusted text. [line] and [column] count from 1, the column in code
 * points (a character outside the basic plane is one). [document] points
 * at another document of the same text that the problem refers to, from 0: the first one of a duplicate object, the
 * CustomResourceDefinition that defines an unknown kind, the Namespace that has to be applied first.
 */
data class ManifestProblem(
    val kind: Kind,
    val line: Int? = null,
    val column: Int? = null,
    val path: String? = null,
    val document: Int? = null,
) {
    enum class Kind(val blocking: Boolean = true) {
        /** The text is longer than a manifest may be (512 KiB). Nothing of it was read. */
        TOO_LARGE,

        /** The text holds more documents than a manifest may (100); the items of a `kind: List` count one each. */
        TOO_MANY_DOCUMENTS,

        /**
         * The text is more than a manifest may be once read, whatever its size: it nests deeper than 256 levels, holds
         * more than 2,000,000 values or a key longer than 4,096 characters, or its aliases expand to more than 100,000
         * values or to more than 4 MiB of JSON in all (billion laughs). The YAML reader's and the gateway's bounds against
         * hostile text. Nothing of it was read.
         */
        TOO_COMPLEX,

        /** Not YAML; a Helm template's `{{ }}` is one. */
        SYNTAX,
        DUPLICATE_KEY,

        /** A document that is not one object (a mapping). */
        NOT_AN_OBJECT,

        /** `apiVersion`, `kind` or `metadata.name` is missing or not text; [path] names which. */
        IDENTITY_MISSING,

        /** `metadata.generateName` without a name: server-side apply needs a name. */
        GENERATE_NAME,

        /** A `kind: List` inside a `kind: List`. */
        NESTED_LIST,

        /** A list kind other than `v1` `List` (`PodList`): what `kubectl get -o yaml` prints, not something to apply. */
        LIST_KIND,

        /** The same object (kind, namespace and name) a second time; [document] is the first. */
        DUPLICATE_OBJECT,

        /**
         * The cluster does not serve this kind at this version; [document] is a CRD of the same text that defines it, to
         * apply first. Reading such a text refreshes the cluster's discovery at most once per CRD name in a session, and
         * again now and then for a while after that CRD was applied in it (`ApplyManifest` notes it); preparing never
         * refreshes it.
         */
        UNKNOWN_KIND,

        /** The kind cannot be applied: its resource does not list `patch` (`TokenReview`, `Binding`, `Eviction`). */
        NOT_APPLICABLE,

        /** A cluster-scoped kind with `metadata.namespace`. The app does not drop it silently. */
        NAMESPACE_NOT_ALLOWED,

        /** A namespaced kind without a namespace, and no default namespace to put in. */
        NAMESPACE_MISSING,

        /**
         * A field only the server writes ([path]): `status`, `metadata.managedFields`, `uid`, `resourceVersion`,
         * `generation`, `creationTimestamp`, `deletionTimestamp`, `deletionGracePeriodSeconds`, `selfLink`, or the
         * annotation `kubectl.kubernetes.io/last-applied-configuration`. One action removes them all from the text.
         */
        SERVER_FIELD,

        /** The marker of a masked value's token (`⟪masked:`) where no token of this text's own seal stands. */
        MASKED_TOKEN,

        /** A Secret's `data` or `stringData` value: refused until the values are sealed at entry (step A6). */
        SECRET_VALUES,

        /** The object's body would be larger than the API server stores (1 MiB). */
        BODY_TOO_LARGE,

        /** The prepared object is not the one the document names: another kind, version, name or namespace. */
        IDENTITY_CHANGED,

        /**
         * The prepared object's `metadata.resourceVersion` is not the one of the live object the gateway read (or is
         * there for an object that does not exist): the apply would be stale or blind for a reason nobody can see.
         */
        VERSION_CHANGED,

        /** The object on the cluster was cut when it was read: the review could not show what the apply changes. */
        LIVE_OBJECT_CUT,

        /** The schema does not know the field; the server's strict dry run decides. */
        UNKNOWN_FIELD(blocking = false),

        /** The schema expects another type; the server's dry run decides. */
        TYPE_MISMATCH(blocking = false),
    }
}

/**
 * One document of a manifest as the read gateway split and checked it (M4-8 design, sections 3.2 to 3.7): where it
 * stands in [text] ([lines], from 1), what it applies to ([target]: the kind, the namespace the apply uses, the name), and
 * what is wrong with it. A `kind: List` gives one document per item, each with its own lines.
 *
 * [text] is the whole text the document was read from, as the editor shows it: never a Secret's value (the values are
 * refused until step A6 seals them at entry). [defaultNamespace] is the screen's namespace the read put in where the
 * manifest names none ([namespaceFromDefault]); the prepare uses the same, so the review names the namespace the body
 * carries.
 *
 * Only the read gateway makes a document, through the [EditFactory] the domain hands it; `PrepareManifest` compares the
 * prepared object with it. `ReadManifest` binds each document to the [cluster] it was read on (M4-8 review M2): the
 * default namespace and the discovery it was checked against are that cluster's, so no other cluster prepares it.
 */
class ManifestDocument private constructor(
    val text: String,
    val defaultNamespace: String?,
    /** The document's place among the objects of the text, from 0. */
    val index: Int,
    val lines: IntRange,
    /** `apiVersion` as the manifest writes it; null when it names none. */
    val apiVersion: String?,
    /** The object it applies to; null when the manifest does not name a kind, a version and a name. */
    val target: ObjectRef?,
    /** The namespace of [target] is [defaultNamespace]: the manifest names none. */
    val namespaceFromDefault: Boolean,
    val problems: List<ManifestProblem>,
    /**
     * The document of the same text that is the `v1` Namespace [target] stands in, from 0, or null: found in the text
     * alone, nothing read from the cluster. A dry run that answers that namespace is missing can then say "apply that
     * document first".
     */
    val namespaceDocument: Int? = null,
    /** The cluster `ReadManifest` read it on; null until then, and then no use case takes it. */
    val cluster: ClusterId? = null,
) {
    /** This document, read on [cluster]. */
    internal fun boundTo(cluster: ClusterId): ManifestDocument =
        ManifestDocument(text, defaultNamespace, index, lines, apiVersion, target, namespaceFromDefault, problems, namespaceDocument, cluster)

    /** Whether the document can be prepared: it names its object and has no blocking problem. */
    val ready: Boolean get() = target != null && apiVersion != null && problems.none { it.kind.blocking }

    override fun toString(): String =
        "ManifestDocument(#$index, lines $lines, ${target?.label ?: "unnamed"}, ${problems.size} problems)"

    internal companion object {
        fun of(
            text: String,
            defaultNamespace: String?,
            index: Int,
            lines: IntRange,
            apiVersion: String?,
            target: ObjectRef?,
            namespaceFromDefault: Boolean,
            problems: List<ManifestProblem>,
            namespaceDocument: Int? = null,
        ): ManifestDocument = ManifestDocument(text, defaultNamespace, index, lines, apiVersion, target, namespaceFromDefault, problems, namespaceDocument)
    }
}

/**
 * A manifest's text as the read gateway read it: its [documents] in the order of the text, and the [problems] of the
 * text as a whole (too large, too many documents, not YAML at all), which leave no document to apply.
 */
class ManifestReading private constructor(
    val text: String,
    val defaultNamespace: String?,
    val documents: List<ManifestDocument>,
    val problems: List<ManifestProblem>,
) {
    override fun toString(): String = "ManifestReading(${text.length} chars, ${documents.size} documents, ${problems.size} problems)"

    /** This reading with each document bound to [cluster] (review M2). */
    internal fun boundTo(cluster: ClusterId): ManifestReading = ManifestReading(text, defaultNamespace, documents.map { it.boundTo(cluster) }, problems)

    internal companion object {
        fun of(text: String, defaultNamespace: String?, documents: List<ManifestDocument>, problems: List<ManifestProblem>): ManifestReading =
            ManifestReading(text, defaultNamespace, documents, problems)
    }
}

/**
 * One document of a manifest checked by the read gateway and ready for its dry run (M4-8 design, sections 4.1 and 4.2).
 *
 * [live] is the object as the gateway read it right before it rendered the body: the diff's base, masked, with its owners,
 * list keys and `resourceVersion`, which the body carries, so a change since is a stale conflict. Null when there is no
 * such object: the apply creates it, and the body carries no `resourceVersion`.
 *
 * [body] is the canonical JSON the dry run sends, the permit and the receipt bind and the write channel compares byte for
 * byte: the document as decoded, with the default namespace where it names none and the live `resourceVersion`. Internal
 * to the domain, out of [toString], never logged. [content] is the same object as a masked tree, for the diff. Only the
 * read gateway makes one, through the [EditFactory] the domain hands it, so a screen can neither make one nor read its
 * body.
 */
class PreparedManifest private constructor(
    val document: ManifestDocument,
    val apiVersion: String,
    val ref: ObjectRef,
    val live: EditBase?,
    internal val body: String,
    val content: FieldNode.Fields,
    val listKeys: ListKeys = ListKeys.NONE,
    /** Whether the kind has a `status` subresource: then the diff leaves `status` out. */
    val statusSubresource: Boolean = false,
    /** The schema's advice; never blocking. */
    val hints: List<ManifestProblem> = emptyList(),
) {
    /** The object does not exist: the apply creates it. */
    val isNew: Boolean get() = live == null

    /** The cluster its document was read on and its object read from; the dry run and the force refuse any other. */
    val cluster: ClusterId? get() = document.cluster

    override fun toString(): String =
        "PreparedManifest(${ref.label}, ${if (live == null) "new" else "at ${live.resourceVersion}"}, ${body.length} chars, ${hints.size} hints)"

    internal companion object {
        fun of(
            document: ManifestDocument,
            apiVersion: String,
            ref: ObjectRef,
            live: EditBase?,
            body: String,
            content: FieldNode.Fields,
            listKeys: ListKeys = ListKeys.NONE,
            statusSubresource: Boolean = false,
            hints: List<ManifestProblem> = emptyList(),
        ): PreparedManifest = PreparedManifest(document, apiVersion, ref, live, body, content, listKeys, statusSubresource, hints)
    }
}

/** What checking one document of a manifest before its dry run gave. */
sealed interface ManifestPreparation {
    class Ready(val manifest: PreparedManifest) : ManifestPreparation {
        override fun toString(): String = "Ready($manifest)"
    }

    /** The document cannot be applied as it stands: each problem with its place. Nothing was sent. */
    data class Invalid(val problems: List<ManifestProblem>) : ManifestPreparation

    /** Reading what the apply needs failed: the live object could not be read (a 403 says which permission is missing). */
    data class Failed(val failure: KubeFailure) : ManifestPreparation
}

/**
 * A manifest's text with the fields of a field-manager conflict taken out ("Leave those fields to their owners", M4-8
 * design 5.4): [text] for the editor, [removed] the lines of the old text that went, so the editor can mark them and undo
 * brings them back, and [unplaced] the fields the gateway could not place in the text, for the user to remove by hand.
 */
data class FieldsLeft(val text: String, val removed: List<IntRange>, val unplaced: List<FieldManagerConflict>) {
    override fun toString(): String = "FieldsLeft(${text.length} chars, ${removed.size} removed, ${unplaced.size} unplaced)"
}

/**
 * A manifest's text without the fields only the server writes ("Remove the server's fields", M4-8 design 3.6), in one
 * action over every document: [text] for the editor, [removed] the lines of the old text that went, so the editor can
 * mark them and undo brings them back, and [unplaced] the server's fields the gateway could not take out of the text
 * as lines (a field in a `{ }` flow mapping, say), each a [ManifestProblem.Kind.SERVER_FIELD] at its place in [text],
 * for the user to remove by hand.
 */
data class ServerFieldsRemoved(val text: String, val removed: List<IntRange>, val unplaced: List<ManifestProblem>) {
    override fun toString(): String = "ServerFieldsRemoved(${text.length} chars, ${removed.size} removed, ${unplaced.size} unplaced)"
}
