package io.github.johnnycube.pock8s.domain.model

/**
 * Points at one object. Keyed on [GroupKind] rather than a version, so a reference taken from an owner reference,
 * an event or a saved route stays valid when the served version changes.
 *
 * [namespace] is null for cluster-scoped objects. Construction does not validate, because references are built from
 * cluster data and saved state; [Names] validates where user input enters.
 */
data class ObjectRef(val kind: GroupKind, val namespace: String?, val name: String) {
    /** `deploy/api`-style label for breadcrumbs: kind and name, lower case kind. */
    val label: String get() = "${kind.kind.lowercase()}/$name"
}

/** One entry of `metadata.ownerReferences`, resolved into the owned object's namespace. */
data class OwnerRef(val ref: ObjectRef, val uid: String, val controller: Boolean)

/**
 * Which namespaces a list covers.
 *
 * [ClusterWide] exists for cluster-scoped kinds such as nodes. It is not the same as [All]: "all namespaces" of a
 * namespaced kind is a choice the user makes and the dock shows, while a cluster-scoped kind has no namespace at all
 * and the namespace chip is shown as not applicable.
 */
sealed interface NamespaceScope {
    data object All : NamespaceScope

    data class Named(val name: String) : NamespaceScope

    data object ClusterWide : NamespaceScope

    companion object {
        /** Validated entry point for user input such as `ns payments`. Returns null for an invalid name. */
        fun named(name: String): Named? = name.trim().takeIf(Names::isDns1123Label)?.let(::Named)

        /** The scope a list of [type] actually uses when the user has chosen [chosen]. */
        fun effective(type: ResourceType, chosen: NamespaceScope): NamespaceScope = when {
            !type.namespaced -> ClusterWide
            chosen == ClusterWide -> All
            else -> chosen
        }
    }
}

/** A client-side or selector filter on a list, as typed in the palette or chosen on a chip. */
sealed interface ListFilter {
    /** `/text` filters by regex. `/!text` inverts the match. */
    data class Text(val pattern: String, val inverse: Boolean = false) : ListFilter

    /**
     * The selector a drill came with, the pods of a Deployment: the list itself, not a filter on it. Applied by the
     * server. What the user types after `-l` is a checked [LabelSelector] on the route instead.
     */
    data class Label(val selector: String) : ListFilter
}

/** Server-side selectors of a list or watch: `labelSelector` and `fieldSelector`. */
data class Selectors(val labels: String? = null, val fields: String? = null) {
    val isEmpty: Boolean get() = labels == null && fields == null

    companion object {
        val None: Selectors = Selectors()
    }
}

/**
 * What a live list shows. [ownerUid] restricts rows to objects owned by that uid; the server cannot filter by owner,
 * so the use case filters, which is how a CronJob drills to its Jobs.
 */
data class ListQuery(
    val kind: GroupKind,
    val scope: NamespaceScope,
    val selectors: Selectors = Selectors.None,
    val ownerUid: String? = null,
)

/** Validation of names that come from users. Names from the cluster are taken as they are. */
object Names {
    private val dns1123Label = Regex("^[a-z0-9]([-a-z0-9]*[a-z0-9])?$")
    private const val MAX_LABEL_LENGTH = 63

    /** Namespace names are DNS-1123 labels. The library rejects anything else, so the app rejects it first. */
    fun isDns1123Label(value: String): Boolean = value.length <= MAX_LABEL_LENGTH && dns1123Label.matches(value)
}

/**
 * Builds label selector strings from object content, for drill-downs. An empty selector selects everything, so these
 * return null for it: a drill must never turn into "all pods".
 */
object LabelSelectors {
    /** A `metav1.LabelSelector` (`matchLabels` and `matchExpressions`), as workloads and Jobs carry in `spec.selector`. */
    fun fromLabelSelector(node: FieldNode?): String? {
        val selector = node as? FieldNode.Fields ?: return null
        val parts = mutableListOf<String>()
        (selector["matchLabels"] as? FieldNode.Fields)?.entries?.forEach { field ->
            val value = (field.value as? FieldNode.Text)?.value ?: return@forEach
            parts += "${field.name}=$value"
        }
        (selector["matchExpressions"] as? FieldNode.Items)?.values?.forEach { item ->
            val expression = item as? FieldNode.Fields ?: return@forEach
            val key = (expression["key"] as? FieldNode.Text)?.value ?: return@forEach
            val values = (expression["values"] as? FieldNode.Items)?.values.orEmpty().mapNotNull { (it as? FieldNode.Text)?.value }
            when ((expression["operator"] as? FieldNode.Text)?.value) {
                "In" -> parts += "$key in (${values.joinToString(",")})"
                "NotIn" -> parts += "$key notin (${values.joinToString(",")})"
                "Exists" -> parts += key
                "DoesNotExist" -> parts += "!$key"
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    /** A plain map selector, as a Service or ReplicationController carries in `spec.selector`. */
    fun fromMap(node: FieldNode?): String? {
        val map = node as? FieldNode.Fields ?: return null
        val parts = map.entries.mapNotNull { field -> (field.value as? FieldNode.Text)?.value?.let { "${field.name}=$it" } }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(",")
    }
}
