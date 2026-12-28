package io.github.johnnycube.pock8s.ui.context

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.context_cluster_description
import io.github.johnnycube.pock8s.ui.resources.context_cluster_insecure
import io.github.johnnycube.pock8s.ui.resources.context_cluster_read_only
import io.github.johnnycube.pock8s.ui.resources.context_cluster_write_window
import io.github.johnnycube.pock8s.ui.resources.context_demo_description
import io.github.johnnycube.pock8s.ui.resources.context_kind_description
import io.github.johnnycube.pock8s.ui.resources.context_namespace_all
import io.github.johnnycube.pock8s.ui.resources.context_namespace_all_description
import io.github.johnnycube.pock8s.ui.resources.context_namespace_cluster_scoped
import io.github.johnnycube.pock8s.ui.resources.context_namespace_description
import io.github.johnnycube.pock8s.ui.speech.spokenCountdown
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration

/** One of the three context values every screen shows. */
enum class ContextSlot { CLUSTER, NAMESPACE, KIND }

/**
 * A cluster as the chrome shows it: code, name, environment and the guard-rail state. Built from the domain's
 * `ClusterConfig` by the shell; the colour comes from the theme through [environment], never from here.
 */
@Immutable
data class ClusterBadge(
    val id: ClusterId,
    /** Two to four characters, for example `PRD`. */
    val code: String,
    val name: String,
    val environment: Environment,
    /** Writes need a write window (policy `WRITE_WINDOW`) and none is open. Shows the lock. */
    val readOnly: Boolean,
    /** TLS is not verified (homelab opt-in). Shows the permanent warning badge. */
    val insecure: Boolean = false,
    /** Time left in an open write window, shown as a countdown in the chip. */
    val writeWindowLeft: Duration? = null,
    /** The demo cluster: everything on it is made up. Shows the word ([DemoMark]). */
    val demo: Boolean = false,
)

/** A kind as the chrome shows it: the short name in the dock (`po`, `deploy`, `hr`), the plural where there is room. */
@Immutable
data class KindBadge(val kind: GroupKind, val shortName: String, val plural: String)

/** One drill level above the list, for the breadcrumb: `deploy/api`, `pod/api-7d9f8-x2k4q`. From the cluster. */
@Immutable
data class Crumb(val label: String)

/**
 * What the dock, the rail and the breadcrumb show. One state for all three, so a window that is resized from compact to
 * expanded shows the same values in the other chrome.
 */
@Immutable
data class ContextBarState(
    /** Null before the first cluster is added. */
    val cluster: ClusterBadge? = null,
    /** [NamespaceScope.ClusterWide] while the kind is cluster-scoped. */
    val namespace: NamespaceScope? = null,
    val kind: KindBadge? = null,
    /** Running logs, terminals and port-forwards. The badge is hidden at 0. */
    val activityCount: Int = 0,
    /** Drill levels above the list root, oldest first. */
    val crumbs: List<Crumb> = emptyList(),
    /** Slots with a previous value, so a long press has somewhere to go. */
    val hasPrevious: Set<ContextSlot> = emptySet(),
)

/** What the rail lists on expanded windows: every cluster, and the pinned and recent kinds of the active one. */
@Immutable
data class RailState(val clusters: List<ClusterBadge> = emptyList(), val kinds: List<KindBadge> = emptyList())

/** Callbacks of the context chrome. Plain lambdas, so a stateless screen forwards them as intents. */
@Immutable
class ContextBarActions(
    val onHome: () -> Unit = {},
    val onPick: (ContextSlot) -> Unit = {},
    val onPrevious: (ContextSlot) -> Unit = {},
    val onActivity: () -> Unit = {},
    val onCommand: () -> Unit = {},
    /** Breadcrumb drill level, 0 being the list root. */
    val onCrumb: (Int) -> Unit = {},
    /** Rail: switch straight to a cluster or a kind, one interaction. */
    val onCluster: (ClusterId) -> Unit = {},
    val onKind: (GroupKind) -> Unit = {},
    val onSettings: () -> Unit = {},
)

/** The namespace as text: the name, `all`, or a dash for a cluster-scoped kind. */
@Composable
fun namespaceLabel(namespace: NamespaceScope?): String = when (namespace) {
    is NamespaceScope.Named -> namespace.name
    NamespaceScope.All -> stringResource(Res.string.context_namespace_all)
    NamespaceScope.ClusterWide, null -> "–"
}

@Composable
internal fun namespaceDescription(namespace: NamespaceScope?): String = when (namespace) {
    is NamespaceScope.Named -> stringResource(Res.string.context_namespace_description, namespace.name)
    NamespaceScope.All -> stringResource(Res.string.context_namespace_all_description)
    NamespaceScope.ClusterWide, null -> stringResource(Res.string.context_namespace_cluster_scoped)
}

@Composable
internal fun clusterDescription(cluster: ClusterBadge): String {
    val parts = buildList {
        add(environmentName(cluster.environment))
        val window = cluster.writeWindowLeft
        if (window != null) {
            add(stringResource(Res.string.context_cluster_write_window, spokenCountdown(window)))
        } else if (cluster.readOnly) {
            add(stringResource(Res.string.context_cluster_read_only))
        }
        if (cluster.insecure) add(stringResource(Res.string.context_cluster_insecure))
    }
    val words = if (cluster.demo) Res.string.context_demo_description else Res.string.context_cluster_description
    return stringResource(words, "${cluster.code} ${cluster.name}", parts.joinToString(", "))
}

@Composable
internal fun kindDescription(kind: KindBadge): String = stringResource(Res.string.context_kind_description, kind.plural)

/** `9:41` for a write window countdown. */
fun countdown(left: Duration): String {
    val seconds = left.inWholeSeconds.coerceAtLeast(0)
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
