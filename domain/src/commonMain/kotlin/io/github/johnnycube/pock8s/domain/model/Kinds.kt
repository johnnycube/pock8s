package io.github.johnnycube.pock8s.domain.model

/**
 * API group and kind, for example `apps` and `Deployment`. The one identity of a kind in the app: routes, preferences,
 * recents, drill rules, the guard and descriptors all key on it.
 *
 * It carries no version, so a server that moves a CRD from `v1beta1` to `v1` keeps the user's place; the version is
 * resolved through discovery when a request is made.
 *
 * Kubernetes spells the core group as the empty string (`apiVersion: v1`), while RBAC tooling, kubectl output, k9s
 * aliases and hand-written descriptors often say `core`. Comparing raw strings would let `core/Secret` slip past a
 * guard rule written for `""/Secret` and split caches and favourites, so the group is normalised here and nowhere
 * else. The constructor normalises instead of rejecting, because these strings come from clusters and files.
 */
class GroupKind(group: String, kind: String) {
    /** Lower case, `""` for the core group. API groups are DNS names, so case carries no meaning. */
    val group: String = normaliseGroup(group)

    val kind: String = kind.trim()

    val isCore: Boolean get() = group == CORE_GROUP

    /**
     * What the server most likely calls a list of this kind (`pods`, `ingresses`, `networkpolicies`): the name to show
     * while discovery loads or is denied, never one to send. An irregular plural is found out by discovery alone.
     */
    val likelyPlural: String
        get() {
            val name = this.kind.lowercase()
            return when {
                name.isEmpty() || name == "endpoints" || name.endsWith("metrics") -> name
                HISSES.any(name::endsWith) -> name + "es"
                name.endsWith("y") && name.length > 1 && name[name.length - 2] !in VOWELS -> name.dropLast(1) + "ies"
                else -> name + "s"
            }
        }

    override fun equals(other: Any?): Boolean = other is GroupKind && other.group == group && other.kind == kind

    override fun hashCode(): Int = 31 * group.hashCode() + kind.hashCode()

    /** The form kubectl accepts, for example `Deployment.apps`, or `Pod` for the core group. */
    override fun toString(): String = if (isCore) kind else "$kind.$group"

    companion object {
        const val CORE_GROUP: String = ""

        private const val CORE_ALIAS = "core"

        private const val VOWELS = "aeiou"

        private val HISSES = listOf("s", "x", "ch", "sh")

        fun normaliseGroup(group: String): String {
            val trimmed = group.trim().lowercase()
            return if (trimmed == CORE_ALIAS) CORE_GROUP else trimmed
        }

        /** `v1` is the core group, `apps/v1` is `apps`. Use [GroupVersionKind.fromApiVersion] when the version matters. */
        fun fromApiVersion(apiVersion: String, kind: String): GroupKind {
            val slash = apiVersion.indexOf('/')
            return GroupKind(if (slash < 0) CORE_GROUP else apiVersion.substring(0, slash), kind)
        }

        val POD: GroupKind = GroupKind(CORE_GROUP, "Pod")
        val NODE: GroupKind = GroupKind(CORE_GROUP, "Node")
        val NAMESPACE: GroupKind = GroupKind(CORE_GROUP, "Namespace")
        val SERVICE: GroupKind = GroupKind(CORE_GROUP, "Service")
        val SECRET: GroupKind = GroupKind(CORE_GROUP, "Secret")
        val CONFIG_MAP: GroupKind = GroupKind(CORE_GROUP, "ConfigMap")
        val EVENT: GroupKind = GroupKind(CORE_GROUP, "Event")
        val PERSISTENT_VOLUME_CLAIM: GroupKind = GroupKind(CORE_GROUP, "PersistentVolumeClaim")
        val DEPLOYMENT: GroupKind = GroupKind("apps", "Deployment")
        val STATEFUL_SET: GroupKind = GroupKind("apps", "StatefulSet")
        val DAEMON_SET: GroupKind = GroupKind("apps", "DaemonSet")
        val REPLICA_SET: GroupKind = GroupKind("apps", "ReplicaSet")
        val JOB: GroupKind = GroupKind("batch", "Job")
        val CRON_JOB: GroupKind = GroupKind("batch", "CronJob")
        val CUSTOM_RESOURCE_DEFINITION: GroupKind = GroupKind("apiextensions.k8s.io", "CustomResourceDefinition")

        /** Kinds known to have no namespace before the server's answer says so. */
        val CLUSTER_KINDS: Set<GroupKind> = setOf(NODE, NAMESPACE, CUSTOM_RESOURCE_DEFINITION)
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

    /** An object of this type can be edited as YAML: its save is an update. */
    val canUpdate: Boolean get() = UPDATE in verbs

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
        const val UPDATE = "update"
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
    /**
     * Group versions (`metrics.k8s.io/v1beta1`) the server marked stale in aggregated discovery: an aggregated API whose
     * backend does not answer. Their kinds may still be listed, from the server's cache.
     */
    val staleGroupVersions: Set<String> = emptySet(),
) {
    /** Preferred version of each kind, in discovery order. This is what pickers show. */
    val preferred: List<ResourceType> get() = types.filter { it.preferred }

    /**
     * The served type of [kind], preferring the preferred version. Names typed by users resolve through the palette's
     * `KindIndex` (see `ResolveKind`), the one place that decides which kind a word means.
     */
    fun find(kind: GroupKind): ResourceType? =
        types.firstOrNull { it.groupKind == kind && it.preferred } ?: types.firstOrNull { it.groupKind == kind }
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
