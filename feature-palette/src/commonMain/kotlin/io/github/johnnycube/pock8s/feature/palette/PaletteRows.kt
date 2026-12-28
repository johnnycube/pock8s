package io.github.johnnycube.pock8s.feature.palette

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterHits
import io.github.johnnycube.pock8s.domain.model.ContextChange
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.SearchPolicy
import io.github.johnnycube.pock8s.domain.model.SearchScope
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.domain.palette.PaletteSlot
import io.github.johnnycube.pock8s.domain.palette.PaletteSlots
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteResolution
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteSuggestion
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteSuggestions
import io.github.johnnycube.pock8s.domain.usecase.browse.Picker
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextSlot

/**
 * Builds the palette's rows. Pure, so ranking is tested without a screen.
 *
 * Order, top first: the line itself (the top hit), the qualified choices of an ambiguous word, the suggestions for the
 * caret's slot (kinds, namespaces, clusters or the parts that may follow), matching objects, pinned lines, recent
 * lines. Sheets draw the same order from the input upward.
 */
internal object PaletteRows {
    const val MAX_OBJECTS = 8
    const val MAX_HISTORY = 5

    /**
     * The kinds RBAC denies listing in [namespace] of the active cluster, as the kind picker's counter row has them.
     * A line that goes to another namespace or cluster is not judged by them: only that scope's own review could.
     */
    data class Restricted(val kinds: Set<GroupKind>, val namespace: NamespaceScope?) {
        fun covers(kind: GroupKind, change: ContextChange? = null): Boolean =
            kind in kinds && change?.cluster == null && (change?.namespace == null || change.namespace == namespace)

        companion object {
            val None = Restricted(emptySet(), null)
        }
    }

    /**
     * [input] is the line as typed; [command] is what the top row runs, the typed line or the same line with the best
     * listed match filled in, and [resolution] is the resolver's answer for [command].
     */
    fun build(
        input: String,
        command: String,
        resolution: PaletteResolution,
        suggestions: PaletteSuggestions,
        catalog: KindCatalog?,
        clusters: List<ClusterConfig>,
        history: PickerHistory,
        objects: List<ResourceRow>,
        restricted: Restricted = Restricted.None,
        scope: SearchScope = SearchScope.CLUSTER,
        /** One per cluster, in the search's order, while [scope] is all clusters. */
        clusterHits: List<ClusterHits> = emptyList(),
    ): List<PaletteRow> {
        val line = input.trim()
        val run = command.trim()
        val pins = history.favourites
        // A lone `@` or a `-` on its way to `-A` is not a mistake yet: its suggestions lead on, not a "not a command" row.
        val preview = preview(run, resolution, catalog, clusters, restricted)
            ?.takeUnless { it is Preview.Invalid && unfinished(suggestions) }
        val top = preview?.let { PaletteRow.Command(run, it, pinned = run in pins) }
        val choices = (resolution as? PaletteResolution.ChooseKind)?.let { choose ->
            val first = PaletteSlots.tokens(input).firstOrNull() ?: return@let emptyList()
            choose.choices.map { PaletteRow.Choice(it, PaletteSlots.replace(input, first, it)) }
        }.orEmpty()
        val completions = suggestions.items.map { row(it, restricted) }
        val search = (preview as? Preview.Search)?.text
        // The switch only where it changes something: a shorter line searches the list in view whatever the scope.
        val across = search != null && search.length >= SearchPolicy.MIN_QUERY
        // The scope switch sits right under the line it changes.
        val scopeRow = PaletteRow.Scope(scope).takeIf { across }
        val objectRows = when {
            search == null -> emptyList()
            across && scope == SearchScope.ALL_CLUSTERS -> acrossClusters(clusterHits, clusters)
            else -> objects.filter { it.ref.name.contains(search, ignoreCase = true) }.take(MAX_OBJECTS).map {
                PaletteRow.Object(it.ref, it.health.shown, it.health.reason)
            }
        }
        fun matches(text: String) = line.isEmpty() || (text.contains(line, ignoreCase = true) && text != line)
        val pinRows = pins.filter(::matches).take(MAX_HISTORY).map { PaletteRow.Pin(it) }
        val recentRows = history.recents
            .filter { it !in pins && matches(it) }
            .take(MAX_HISTORY)
            .map { PaletteRow.Recent(it, pinned = false) }
        return listOfNotNull(top, scopeRow) + choices + completions + objectRows + pinRows + recentRows
    }

    /** A result row per cluster, its hits under it. A hit is a name only: no health is known without reading it. */
    private fun acrossClusters(results: List<ClusterHits>, clusters: List<ClusterConfig>): List<PaletteRow> {
        val badges = clusters.associate { it.id to badge(it) }
        return results.flatMap { result ->
            val badge = badges[result.cluster] ?: return@flatMap emptyList()
            val cutAt = result.cut.minOfOrNull { it.read }
            listOf(PaletteRow.ClusterResult(badge, result.status, result.hits.size + result.more, result.more, cutAt)) +
                result.hits.map { PaletteRow.Object(it, health = null, reason = null, cluster = badge) }
        }
    }

    private fun unfinished(suggestions: PaletteSuggestions): Boolean {
        if (suggestions.items.isEmpty()) return false
        return when (val slot = suggestions.slot) {
            is PaletteSlot.Context -> slot.sigil && slot.query.isEmpty()
            is PaletteSlot.Namespace -> slot.query.startsWith("-") && slot.query != "-A"
            else -> false
        }
    }

    private fun row(suggestion: PaletteSuggestion, restricted: Restricted): PaletteRow = when (suggestion) {
        is PaletteSuggestion.Kind -> PaletteRow.Kind(
            kind = suggestion.type.groupKind,
            plural = suggestion.type.plural,
            shortNames = suggestion.type.shortNames,
            group = suggestion.type.group,
            match = suggestion.match,
            edit = suggestion.edit,
            ghost = suggestion.ghost,
            restricted = restricted.covers(suggestion.type.groupKind),
        )
        is PaletteSuggestion.Namespace ->
            PaletteRow.Namespace(suggestion.name, suggestion.match, suggestion.current, suggestion.edit, suggestion.ghost)
        is PaletteSuggestion.AllNamespaces -> PaletteRow.AllNamespaces(suggestion.current, suggestion.edit, suggestion.ghost)
        is PaletteSuggestion.NamespacePicker -> PaletteRow.NamespacePicker(suggestion.line)
        is PaletteSuggestion.Cluster -> PaletteRow.Cluster(
            cluster = badge(suggestion.cluster),
            nameMatch = suggestion.nameMatch,
            codeMatch = suggestion.codeMatch,
            active = suggestion.active,
            edit = suggestion.edit,
            ghost = suggestion.ghost,
        )
        is PaletteSuggestion.Grammar -> PaletteRow.Grammar(suggestion.part, suggestion.edit)
    }

    fun preview(
        line: String,
        resolution: PaletteResolution,
        catalog: KindCatalog?,
        clusters: List<ClusterConfig>,
        restricted: Restricted = Restricted.None,
    ): Preview? =
        when (resolution) {
            PaletteResolution.Empty -> null
            is PaletteResolution.ChangeContext -> {
                val change = resolution.context
                val cluster = change.cluster?.let { id -> clusters.firstOrNull { it.id == id } }?.let(::badge)
                val kind = change.kind
                when {
                    kind != null -> Preview.GoTo(
                        kind = kind,
                        plural = catalog?.find(kind)?.plural ?: kind.likelyPlural,
                        namespace = change.namespace,
                        cluster = cluster,
                        filter = resolution.filter,
                        labels = resolution.labels,
                        restricted = restricted.covers(kind, change),
                    )
                    cluster != null -> Preview.SwitchCluster(cluster)
                    change.namespace != null -> Preview.SwitchNamespace(change.namespace!!)
                    else -> null
                }
            }
            is PaletteResolution.ApplyFilter -> Preview.Filter(resolution.filter, resolution.labels)
            is PaletteResolution.OpenPicker -> Preview.OpenPicker(slotOf(resolution.picker))
            is PaletteResolution.Navigate -> when (val target = resolution.target) {
                NavTarget.Home -> Preview.Open(Destination.HOME)
                NavTarget.Activity -> Preview.Open(Destination.ACTIVITY)
                NavTarget.Settings -> Preview.Open(Destination.SETTINGS)
                NavTarget.ImportCluster -> Preview.Open(Destination.ADD_CLUSTER)
                is NavTarget.Detail -> Preview.OpenDetail(target.ref)
                is NavTarget.Logs -> Preview.OpenLogs(target.target.ref)
                is NavTarget.Access -> Preview.Open(Destination.ACCESS)
                is NavTarget.Apply -> Preview.Open(Destination.APPLY)
                is NavTarget.HelmReleases -> Preview.Open(Destination.HELM)
                else -> Preview.Invalid(line)
            }
            is PaletteResolution.Search -> Preview.Search(resolution.text)
            is PaletteResolution.NotAvailable -> Preview.NotAvailable(firstWord(line), resolution.reason)
            is PaletteResolution.NotOffered -> Preview.NotAvailable(firstWord(line), resolution.reason)
            is PaletteResolution.Denied -> Preview.Denied(firstWord(line), resolution.missing)
            is PaletteResolution.ChooseKind -> Preview.Choose(resolution.word)
            is PaletteResolution.Invalid -> Preview.Invalid(line)
            is PaletteResolution.InvalidSelector -> Preview.InvalidSelector(resolution.problem)
        }

    fun slotOf(picker: Picker): ContextSlot = when (picker) {
        Picker.CLUSTER -> ContextSlot.CLUSTER
        Picker.NAMESPACE -> ContextSlot.NAMESPACE
        Picker.KIND -> ContextSlot.KIND
    }

    private fun badge(config: ClusterConfig) = ClusterBadge(
        id = config.id,
        code = config.profile.code,
        name = config.name,
        environment = config.profile.environment,
        readOnly = config.profile.writePolicy == WritePolicy.WRITE_WINDOW,
        insecure = config.insecure,
        demo = config.id.isDemo,
    )

    private fun firstWord(line: String): String = line.removePrefix(":").trim().substringBefore(' ')
}
