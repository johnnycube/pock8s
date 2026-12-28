package io.github.johnnycube.pock8s.feature.shell.picker

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.feature.shell.ShellBadges
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import kotlin.time.Duration

/** A value a picker row sets. */
sealed interface PickerValue {
    data class Cluster(val id: ClusterId) : PickerValue

    data class Namespace(val scope: NamespaceScope) : PickerValue

    data class Kind(val kind: GroupKind) : PickerValue

    /** What favourites and recents store for this value: the namespace name, or `Deployment.apps`. */
    val historyValue: String
        get() = when (this) {
            is Cluster -> id.value
            is Namespace -> (scope as? NamespaceScope.Named)?.name.orEmpty()
            is Kind -> kind.toString()
        }
}

@Immutable
data class PickerRow(
    val value: PickerValue,
    /** Cluster name, namespace name or kind plural. From the cluster, so drawn as untrusted text. */
    val label: String,
    /** Kind short names (`deploy`) or nothing. */
    val shortNames: String? = null,
    /** API group of a kind, or the server of a cluster. */
    val detail: String? = null,
    val selected: Boolean = false,
    /** Null when the row has no star (the "all namespaces" row, a restricted kind). A cluster's star is its pin. */
    val favourite: Boolean? = null,
    /**
     * A kind the user may not list, as far as the app knows: visible, never hidden (CONTRIBUTING.md), with a lock. It still
     * opens: what the app knows is up to a minute old, and the list shows what the server says now.
     */
    val restricted: Boolean = false,
    val cluster: ClusterBadge? = null,
)

/** Sections in the spec's order, from the thumb upward: previous value, favourites, recents, full list. */
enum class SectionKind { PREVIOUS, SCOPE, FAVOURITES, RECENTS, ALL }

@Immutable
data class PickerSection(val kind: SectionKind, val rows: List<PickerRow>)

/** What a picker says about its data when it is not simply the live list. */
enum class PickerNotice {
    /** The cluster is unreachable; these are the last listed namespaces. */
    NAMESPACES_STALE,

    /** Listing namespaces failed or is forbidden; known names are offered and a name can be typed. */
    NAMESPACES_FALLBACK,

    /** The rules review failed: every kind is shown as allowed, and the server stays the authority. */
    KINDS_RULES_UNKNOWN,

    /** Discovery failed; no kinds can be offered until it answers. */
    KINDS_FAILED,
}

@Immutable
data class PickerContent(
    val slot: ContextSlot,
    val sections: List<PickerSection> = emptyList(),
    /** The full list is on its way. What is known already stands in [sections] and can be chosen. */
    val loading: Boolean = false,
    val notice: PickerNotice? = null,
    /** Namespace picker: a typed, valid name not in the list can be used. */
    val manualEntry: Boolean = false,
    /** Kinds the user may not list, as far as the app knows. Behind a counter row (CONTRIBUTING.md: nothing is hidden silently). */
    val restricted: List<PickerRow> = emptyList(),
    /** API groups whose discovery failed; their kinds are missing and the picker says so. */
    val failedGroups: List<String> = emptyList(),
    /**
     * The namespace the "My access" row opens My Access for; null hides the row (the cluster picker, no cluster).
     * A name from the cluster or the kubeconfig, so drawn as untrusted text.
     */
    val accessNamespace: String? = null,
    /** Cluster picker: the active cluster's write window, when the cluster is behind one; null hides the row. */
    val writeWindow: WriteWindowRow? = null,
) {
    val rows: List<PickerRow> get() = sections.flatMap { it.rows }
}

/** The row that opens or closes the active cluster's write window. [left] is null while it is closed. */
@Immutable
data class WriteWindowRow(val cluster: ClusterId, val code: String, val left: Duration?)

/** Builds picker rows from domain state. Pure, so ordering and flags are unit tested. */
internal object PickerContents {
    fun clusters(
        clusters: List<ClusterConfig>,
        active: ClusterId?,
        previous: ClusterId?,
        windows: Map<ClusterId, Duration> = emptyMap(),
    ): PickerContent {
        fun row(config: ClusterConfig) = PickerRow(
            value = PickerValue.Cluster(config.id),
            label = config.name,
            // The demo has no server: the address its configuration carries is none anybody could reach.
            detail = config.endpoint.origin.toString().takeUnless { config.id.isDemo },
            selected = config.id == active,
            favourite = config.pinned,
            cluster = ShellBadges.cluster(config, windows[config.id]),
        )
        val byId = clusters.associateBy { it.id }
        val current = active?.let(byId::get)?.takeIf { it.profile.writePolicy == WritePolicy.WRITE_WINDOW }
        return PickerContent(
            slot = ContextSlot.CLUSTER,
            writeWindow = current?.let { WriteWindowRow(it.id, it.profile.code, windows[it.id]) },
            sections = listOfNotNull(
                previous?.let(byId::get)?.let { PickerSection(SectionKind.PREVIOUS, listOf(row(it))) },
                clusters.filter { it.pinned }.takeIf { it.isNotEmpty() }?.let { PickerSection(SectionKind.FAVOURITES, it.map(::row)) },
                // Without a cluster there is nothing for a heading to stand over.
                clusters.takeIf { it.isNotEmpty() }
                    ?.let { PickerSection(SectionKind.ALL, it.sortedBy { config -> config.name.lowercase() }.map(::row)) },
            ),
        )
    }

    fun namespaces(choices: NamespaceChoices?): PickerContent {
        if (choices == null) return PickerContent(ContextSlot.NAMESPACE, loading = true)
        val favourites = choices.favourites.toSet()
        fun row(name: String) = PickerRow(
            value = PickerValue.Namespace(NamespaceScope.Named(name)),
            label = name,
            selected = choices.current == NamespaceScope.Named(name),
            favourite = name in favourites,
        )
        val allRow = PickerRow(PickerValue.Namespace(NamespaceScope.All), label = "", selected = choices.current == NamespaceScope.All)
        val previous = when (val scope = choices.previous) {
            is NamespaceScope.Named -> row(scope.name)
            NamespaceScope.All -> allRow
            else -> null
        }
        val recents = choices.recents.filter { it !in favourites }
        // The last list without a failure is read again: the cluster is not unreachable.
        val loading = choices.source == NamespaceSource.LOADING ||
            (choices.source == NamespaceSource.STALE && choices.failure == null)
        return PickerContent(
            slot = ContextSlot.NAMESPACE,
            sections = listOfNotNull(
                previous?.let { PickerSection(SectionKind.PREVIOUS, listOf(it)) },
                PickerSection(SectionKind.SCOPE, listOf(allRow)),
                choices.favourites.takeIf { it.isNotEmpty() }?.let { PickerSection(SectionKind.FAVOURITES, it.map(::row)) },
                recents.takeIf { it.isNotEmpty() }?.let { PickerSection(SectionKind.RECENTS, it.map(::row)) },
                // While the first list loads, its place shows that it does, not the few names that are known.
                choices.names.takeIf { it.isNotEmpty() && choices.source != NamespaceSource.LOADING }
                    ?.let { PickerSection(SectionKind.ALL, it.map(::row)) },
            ),
            loading = loading,
            notice = when (choices.source) {
                NamespaceSource.LISTED, NamespaceSource.LOADING -> null
                NamespaceSource.STALE -> PickerNotice.NAMESPACES_STALE.takeUnless { loading }
                NamespaceSource.FALLBACK -> PickerNotice.NAMESPACES_FALLBACK
            },
            manualEntry = choices.manualEntry,
        )
    }

    fun kinds(state: KindsState?, history: PickerHistory, current: GroupKind?, previous: GroupKind?): PickerContent = when (state) {
        null, KindsState.Loading -> PickerContent(ContextSlot.KIND, loading = true)
        is KindsState.Failed -> PickerContent(ContextSlot.KIND, notice = PickerNotice.KINDS_FAILED)
        is KindsState.Ready -> {
            val favourites = history.favourites.toSet()
            val byName = state.listable.associateBy { it.groupKind.toString() }
            fun row(type: ResourceType, restricted: Boolean = false) = PickerRow(
                value = PickerValue.Kind(type.groupKind),
                label = type.plural,
                shortNames = type.shortNames.joinToString(" ").ifEmpty { null },
                detail = ShellBadges.groupLabel(type).ifEmpty { null },
                selected = type.groupKind == current,
                favourite = if (restricted) null else type.groupKind.toString() in favourites,
                restricted = restricted,
            )
            fun rows(names: List<String>) = names.mapNotNull(byName::get).map { row(it) }
            val previousRow = previous?.let { kind -> state.listable.firstOrNull { it.groupKind == kind } }?.let { row(it) }
            val favouriteRows = rows(history.favourites)
            val recentRows = rows(history.recents.filter { it !in favourites })
            PickerContent(
                slot = ContextSlot.KIND,
                sections = listOfNotNull(
                    previousRow?.let { PickerSection(SectionKind.PREVIOUS, listOf(it)) },
                    favouriteRows.takeIf { it.isNotEmpty() }?.let { PickerSection(SectionKind.FAVOURITES, it) },
                    recentRows.takeIf { it.isNotEmpty() }?.let { PickerSection(SectionKind.RECENTS, it) },
                    PickerSection(SectionKind.ALL, state.listable.sortedWith(kindOrder).map { row(it) }),
                ),
                notice = if (state.rulesKnown) null else PickerNotice.KINDS_RULES_UNKNOWN,
                restricted = state.restricted.sortedWith(kindOrder).map { row(it, restricted = true) },
                failedGroups = state.catalog.failedGroups.sorted(),
            )
        }
    }

    /** Core kinds first, then built-in groups (`*.k8s.io` and the unqualified ones), then CRDs; by plural within. */
    private val kindOrder: Comparator<ResourceType> = compareBy<ResourceType>(
        {
            if (it.group.isEmpty()) {
                0
            } else if (!it.group.contains('.') || it.group.endsWith(".k8s.io")) {
                1
            } else {
                2
            }
        },
        { it.plural },
    )
}
