package io.github.johnnycube.pock8s.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One bounded page of names. [remaining] is what the server says it left out (`remainingItemCount`), null when it does
 * not say; [more] is true when there is a next page at all.
 */
data class NamePage(val refs: List<ObjectRef>, val more: Boolean = false, val remaining: Long? = null)

/**
 * Where plain text in the palette looks for names (spec, "Command palette": the cluster pill). All clusters needs
 * [SearchPolicy.MIN_QUERY] characters; a shorter line searches the list in view, and the switch is not shown.
 */
enum class SearchScope {
    /** The list in view of the active cluster, as before M7-2. */
    CLUSTER,

    /** Every cluster: [SearchPolicy.kinds] by name, in live caches first, then one cluster after the other. */
    ALL_CLUSTERS,
}

/**
 * What the search across clusters (backlog M7-2) may cost. Per cluster: `/version` within [reachTimeout], then one page
 * of at most [pageLimit] names per kind of [kinds], [parallelReads] at a time, each within [readTimeout]. Clusters
 * without a live session are read one after the other, so a search holds at most one session beyond the live ones.
 */
data class SearchPolicy(
    val kinds: List<GroupKind> = DEFAULT_KINDS,
    val pageLimit: Int = 200,
    val reachTimeout: Duration = 4.seconds,
    val readTimeout: Duration = 8.seconds,
    val parallelReads: Int = 4,
    /** Hits shown per cluster; the rest are counted. */
    val maxHits: Int = 8,
    /**
     * How long a cluster's names are used again by the next search instead of being read again, while its session has
     * not been renewed or locked since: the line flips between a search and a kind as it is typed.
     */
    val keepNames: Duration = 30.seconds,
) {
    companion object {
        /** The shortest line that searches all clusters. */
        const val MIN_QUERY: Int = 3

        val INGRESS: GroupKind = GroupKind("networking.k8s.io", "Ingress")

        /** Cluster-scoped kinds of the set: read cluster-wide only, never in a fallback namespace. */
        val CLUSTER_SCOPED: Set<GroupKind> = setOf(GroupKind.NAMESPACE, GroupKind.NODE)

        /**
         * The fixed set (owner decision D2): kinds every cluster serves and people look for by name. Secrets are in it:
         * their names are shown in their list too, and the port reads names only.
         */
        val DEFAULT_KINDS: List<GroupKind> = listOf(
            GroupKind.NAMESPACE,
            GroupKind.NODE,
            GroupKind.POD,
            GroupKind.DEPLOYMENT,
            GroupKind.STATEFUL_SET,
            GroupKind.DAEMON_SET,
            GroupKind.JOB,
            GroupKind.CRON_JOB,
            GroupKind.SERVICE,
            INGRESS,
            GroupKind.CONFIG_MAP,
            GroupKind.SECRET,
            GroupKind.PERSISTENT_VOLUME_CLAIM,
        )

        /** The resource of each kind of [DEFAULT_KINDS], for the request and for its RBAC question. */
        val PLURALS: Map<GroupKind, String> = mapOf(
            GroupKind.NAMESPACE to "namespaces",
            GroupKind.NODE to "nodes",
            GroupKind.POD to "pods",
            GroupKind.DEPLOYMENT to "deployments",
            GroupKind.STATEFUL_SET to "statefulsets",
            GroupKind.DAEMON_SET to "daemonsets",
            GroupKind.JOB to "jobs",
            GroupKind.CRON_JOB to "cronjobs",
            GroupKind.SERVICE to "services",
            INGRESS to "ingresses",
            GroupKind.CONFIG_MAP to "configmaps",
            GroupKind.SECRET to "secrets",
            GroupKind.PERSISTENT_VOLUME_CLAIM to "persistentvolumeclaims",
        )

        val Default: SearchPolicy = SearchPolicy()
    }
}

/** A kind of which only the first [read] names were looked at; [total] when the server said how many there are. */
data class NameCut(val kind: GroupKind, val read: Int, val total: Long?)

/** What one cluster gave the search, before any text is matched. */
sealed interface ClusterNames {
    val cluster: ClusterId

    /** Not asked yet: a cluster without a live session waits for the one before it. */
    data class Waiting(override val cluster: ClusterId) : ClusterNames

    /** Being asked. [cached] holds the names its live session's lists already hold, matched meanwhile. */
    data class Searching(override val cluster: ClusterId, val cached: List<ObjectRef> = emptyList()) : ClusterNames

    /**
     * Answered. [refused] kinds the user may not list (cluster-wide nor in [namespace]), [failed] kinds that did not
     * answer, [cut] kinds with more than a page, [unserved] kinds this server does not have. [namespace] is where kinds
     * refused cluster-wide were read instead.
     */
    data class Ready(
        override val cluster: ClusterId,
        val names: List<ObjectRef>,
        val cut: List<NameCut> = emptyList(),
        val refused: Set<GroupKind> = emptySet(),
        val failed: Set<GroupKind> = emptySet(),
        val namespace: String? = null,
        val unserved: Set<GroupKind> = emptySet(),
    ) : ClusterNames

    /** The cluster as a whole could not be read: not reachable, a login needed, a server to review, the app locked. */
    data class Failed(override val cluster: ClusterId, val failure: KubeFailure) : ClusterNames
}

/** The state of one cluster's result row, in the words the palette uses. */
enum class SearchStatus {
    WAITING,
    SEARCHING,

    /** Every kind read in full. */
    DONE,

    /** Read, but a kind had more names than a page: "first 200 per kind". */
    CUT,

    /** Read, but some kinds were refused or failed. */
    PARTIAL,

    /** Every kind the server has refused. */
    FORBIDDEN,

    /** A login is needed. The search never starts one: the row offers it, and only a tap opens the login. */
    SIGN_IN,

    /** The server's certificate needs the user's review: it changed since the pin, or it does not verify. */
    REVIEW_SERVER,

    /**
     * The cluster has no CA pin yet, so the search did not contact it: "Not trusted yet". A tap opens the server trust
     * screen, where the user pins it on "First connection".
     */
    NOT_TRUSTED_YET,

    /** The cluster's client key needs the phone's prompt again. A tap opens the screen that asks. */
    CONFIRM_IDENTITY,

    /** The vault has no credential for the cluster. A tap opens the screen that adds it again. */
    ADD_CREDENTIAL,

    /** The app locked while it searched. */
    LOCKED,
    UNREACHABLE,
}

/** One cluster's row: its status, the matching objects (at most [SearchPolicy.maxHits]) and how many more matched. */
data class ClusterHits(
    val cluster: ClusterId,
    val status: SearchStatus,
    val hits: List<ObjectRef> = emptyList(),
    val more: Int = 0,
    val failure: KubeFailure? = null,
    /** The kinds with more names than a page, for "first N". */
    val cut: List<NameCut> = emptyList(),
) {
    companion object {
        /**
         * Matches [query] against the names of [names], without regard to case: the exact name first, then names that
         * start with it, then the rest that contain it; within one rank by kind as [kinds] orders them, then namespace
         * and name.
         */
        fun of(names: ClusterNames, query: String, kinds: List<GroupKind>, max: Int): ClusterHits {
            val candidates = when (names) {
                is ClusterNames.Waiting, is ClusterNames.Failed -> emptyList()
                is ClusterNames.Searching -> names.cached
                is ClusterNames.Ready -> names.names
            }
            val text = query.trim()
            val found = if (text.isEmpty()) {
                emptyList()
            } else {
                candidates.asSequence()
                    .filter { it.name.contains(text, ignoreCase = true) }
                    .distinct()
                    .sortedWith(
                        compareBy<ObjectRef>(
                            { rank(it.name, text) },
                            { kinds.indexOf(it.kind).let { index -> if (index < 0) kinds.size else index } },
                            { it.namespace.orEmpty() },
                            { it.name },
                        ),
                    )
                    .toList()
            }
            return ClusterHits(
                cluster = names.cluster,
                status = statusOf(names, kinds),
                hits = found.take(max),
                more = (found.size - max).coerceAtLeast(0),
                failure = (names as? ClusterNames.Failed)?.failure,
                cut = (names as? ClusterNames.Ready)?.cut.orEmpty(),
            )
        }

        private fun rank(name: String, text: String): Int = when {
            name.equals(text, ignoreCase = true) -> 0
            name.startsWith(text, ignoreCase = true) -> 1
            else -> 2
        }

        private fun statusOf(names: ClusterNames, kinds: List<GroupKind>): SearchStatus = when (names) {
            is ClusterNames.Waiting -> SearchStatus.WAITING
            is ClusterNames.Searching -> SearchStatus.SEARCHING
            is ClusterNames.Failed -> when {
                names.failure == KubeFailure.VaultLocked -> SearchStatus.LOCKED
                names.failure.resolution == FailureResolution.LOGIN -> SearchStatus.SIGN_IN
                (names.failure as? KubeFailure.TlsUntrusted)?.notPinnedYet == true -> SearchStatus.NOT_TRUSTED_YET
                names.failure.resolution == FailureResolution.SERVER_TRUST -> SearchStatus.REVIEW_SERVER
                names.failure.resolution == FailureResolution.CONFIRM_IDENTITY -> SearchStatus.CONFIRM_IDENTITY
                names.failure.resolution == FailureResolution.ADD_CREDENTIAL -> SearchStatus.ADD_CREDENTIAL
                names.failure is KubeFailure.Forbidden -> SearchStatus.FORBIDDEN
                else -> SearchStatus.UNREACHABLE
            }
            // A kind the server does not have is neither found nor missed: it counts for no status.
            is ClusterNames.Ready -> when {
                (kinds - names.unserved).let { served -> served.isNotEmpty() && names.refused.containsAll(served) } ->
                    SearchStatus.FORBIDDEN
                names.refused.isNotEmpty() || names.failed.isNotEmpty() -> SearchStatus.PARTIAL
                names.cut.isNotEmpty() -> SearchStatus.CUT
                else -> SearchStatus.DONE
            }
        }
    }
}
