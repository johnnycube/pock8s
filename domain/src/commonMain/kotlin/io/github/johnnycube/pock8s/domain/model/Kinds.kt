package io.github.johnnycube.pock8s.domain.model

/**
 * API group and kind, for example `apps` and `Deployment`.
 *
 * This is the identity of a kind across versions. Routes, preferences, recents and drill rules key on it, so a
 * server that moves a CRD from `v1beta1` to `v1` keeps the user's place. The version is resolved through
 * discovery when a request is made.
 *
 * The core group is always the empty string. Kubeconfig files, k9s aliases and users also write it as `core`,
 * so the factory normalises that spelling; two values for one group would split caches and favourites.
 */
class GroupKind private constructor(val group: String, val kind: String) {
    val isCore: Boolean get() = group.isEmpty()

    override fun equals(other: Any?): Boolean = other is GroupKind && other.group == group && other.kind == kind

    override fun hashCode(): Int = 31 * group.hashCode() + kind.hashCode()

    /** `Deployment.apps` or `Pod`, the form kubectl prints in error messages. */
    override fun toString(): String = if (isCore) kind else "$kind.$group"

    companion object {
        operator fun invoke(group: String, kind: String): GroupKind = GroupKind(normaliseGroup(group), kind.trim())

        /** `core` and blank mean the legacy core group served under `/api`. */
        fun normaliseGroup(group: String): String {
            val trimmed = group.trim()
            return if (trimmed == CORE_ALIAS) "" else trimmed
        }

        private const val CORE_ALIAS = "core"

        val Pod: GroupKind = GroupKind("", "Pod")
        val Node: GroupKind = GroupKind("", "Node")
        val Namespace: GroupKind = GroupKind("", "Namespace")
        val Service: GroupKind = GroupKind("", "Service")
        val Secret: GroupKind = GroupKind("", "Secret")
        val ConfigMap: GroupKind = GroupKind("", "ConfigMap")
        val Event: GroupKind = GroupKind("", "Event")
        val PersistentVolumeClaim: GroupKind = GroupKind("", "PersistentVolumeClaim")
        val Deployment: GroupKind = GroupKind("apps", "Deployment")
        val StatefulSet: GroupKind = GroupKind("apps", "StatefulSet")
        val DaemonSet: GroupKind = GroupKind("apps", "DaemonSet")
        val ReplicaSet: GroupKind = GroupKind("apps", "ReplicaSet")
        val Job: GroupKind = GroupKind("batch", "Job")
        val CronJob: GroupKind = GroupKind("batch", "CronJob")
    }
}

/** A kind in one served version, for example `apps/v1 Deployment`. */
data class GroupVersionKind(val groupKind: GroupKind, val version: String) {
    val group: String get() = groupKind.group
    val kind: String get() = groupKind.kind

    /** The value of the `apiVersion` field: `v1` for the core group, `apps/v1` otherwise. */
    val apiVersion: String get() = if (groupKind.isCore) version else "$group/$version"

    companion object {
        /**
         * Reads `apiVersion` and `kind` as they appear in objects, owner references and events. Returns null for
         * malformed values instead of throwing, because these strings come from the cluster.
         */
        fun fromApiVersion(apiVersion: String, kind: String): GroupVersionKind? {
            val text = apiVersion.trim()
            if (text.isEmpty() || kind.isBlank()) return null
            val parts = text.split('/')
            return when {
                parts.size == 1 -> GroupVersionKind(GroupKind("", kind), parts[0])
                parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty() -> GroupVersionKind(GroupKind(parts[0], kind), parts[1])
                else -> null
            }
        }
    }
}

/**
 * One resource type as discovery describes it. Nothing about a kind is hard-coded: verbs, scope, short names and
 * subresources all come from the server, which is what makes unknown CRDs first-class.
 */
data class ResourceType(
    val gvk: GroupVersionKind,
    /** Lower-case plural used in URLs and RBAC rules, for example `deployments`. */
    val plural: String,
    val namespaced: Boolean,
    val verbs: Set<String>,
    val singular: String = "",
    val shortNames: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    /** Subresource names such as `status`, `scale`, `log`. */
    val subresources: Set<String> = emptySet(),
    /**
     * True for the version the server prefers for this group. Pickers offer only preferred types, so a kind
     * served in two versions shows once. Non-preferred types stay addressable by a qualified name.
     */
    val preferred: Boolean = true,
) {
    val groupKind: GroupKind get() = gvk.groupKind
    val group: String get() = gvk.group
    val kind: String get() = gvk.kind

    val canList: Boolean get() = LIST in verbs
    val canWatch: Boolean get() = WATCH in verbs
    val canGet: Boolean get() = GET in verbs

    /** A scale subresource is how unknown CRDs drill to their pods. */
    val hasScale: Boolean get() = SCALE in subresources

    /** `deployments.apps`, or `pods` for the core group. kubectl accepts this form everywhere. */
    val qualifiedName: String get() = if (gvk.groupKind.isCore) plural else "$plural.$group"

    /** Every word that names this type: plural, singular, kind and short names, all lower case. */
    val names: Set<String>
        get() = buildSet {
            add(plural.lowercase())
            if (singular.isNotEmpty()) add(singular.lowercase())
            add(kind.lowercase())
            shortNames.forEach { add(it.lowercase()) }
        }

    private companion object {
        const val LIST = "list"
        const val WATCH = "watch"
        const val GET = "get"
        const val SCALE = "scale"
    }
}

/**
 * All resource types of one cluster with name resolution.
 *
 * Resolution follows kubectl where it matters to users: `po` must mean core pods even when a CRD happens to use
 * `po` as its plural. Candidates are therefore ranked by group first (core, then built-in Kubernetes groups, then
 * everything else), then by how the word matched (plural, singular or kind, short name), then by preferred version.
 * The palette shows the other candidates, so nothing is hidden when a name is ambiguous.
 */
data class KindCatalog(
    val types: List<ResourceType>,
    /** Groups whose discovery failed. Their kinds are missing, and the picker says so instead of hiding it. */
    val failedGroups: Set<String> = emptySet(),
) {
    /** Preferred version of each kind, in discovery order. This is what pickers show. */
    val preferred: List<ResourceType> get() = types.filter { it.preferred }

    fun find(kind: GroupKind): ResourceType? =
        types.firstOrNull { it.groupKind == kind && it.preferred } ?: types.firstOrNull { it.groupKind == kind }

    /** The best match for what the user typed, or null. */
    fun resolve(input: String): ResourceType? = resolveAll(input).firstOrNull()

    /** Every match for what the user typed, best first. Accepts `deploy`, `deployments`, `deployments.apps`, `Deployment`. */
    fun resolveAll(input: String): List<ResourceType> {
        val text = input.trim().lowercase()
        if (text.isEmpty()) return emptyList()
        val qualified = text.indexOf('.').takeIf { it > 0 }?.let { dot ->
            val name = text.substring(0, dot)
            val qualifier = text.substring(dot + 1)
            types.filter { type ->
                name in type.names && (qualifier == type.group.lowercase() || qualifier == "${type.gvk.version.lowercase()}.${type.group.lowercase()}")
            }
        }.orEmpty()
        val plain = types.filter { text in it.names }
        return (qualified + plain).distinct().sortedWith(
            compareBy<ResourceType>(
                { groupRank(it.group) },
                { matchRank(it, text) },
                { if (it.preferred) 0 else 1 },
            ),
        )
    }

    /** True when the word names a kind. Backs the palette parser. */
    fun isKind(word: String): Boolean = resolve(word) != null

    private fun matchRank(type: ResourceType, text: String): Int = when {
        type.plural.lowercase() == text -> 0
        type.singular.lowercase() == text || type.kind.lowercase() == text -> 1
        else -> 2
    }

    private fun groupRank(group: String): Int = when {
        group.isEmpty() -> 0
        '.' !in group || group.endsWith(".k8s.io") -> 1
        else -> 2
    }
}

/** Discovery of one cluster. A cached catalog is served first and replaced when the refresh arrives. */
sealed interface DiscoveryState {
    data object Loading : DiscoveryState

    data class Ready(val catalog: KindCatalog) : DiscoveryState

    data class Failed(val failure: KubeFailure) : DiscoveryState
}

/**
 * Kinds for the kind picker. Nothing is hidden silently: [restricted] kinds sit behind a visible counter row.
 * [rulesKnown] is false when the rules review failed or was incomplete; unknown is treated as allowed until the
 * server denies it, because RBAC checks in the app are comfort only.
 */
sealed interface KindsState {
    data object Loading : KindsState

    data class Ready(
        val catalog: KindCatalog,
        val listable: List<ResourceType>,
        val restricted: List<ResourceType>,
        val rulesKnown: Boolean,
    ) : KindsState

    data class Failed(val failure: KubeFailure) : KindsState
}
