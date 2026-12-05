package io.github.johnnycube.pock8s.feature.palette

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.domain.palette.PaletteParser
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteResolution
import io.github.johnnycube.pock8s.domain.usecase.browse.Picker
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextSlot

/**
 * Builds the palette's rows. Pure, so ranking is tested without a screen.
 *
 * Order, top first: the line itself, the qualified choices of an ambiguous word, kinds completing the first word,
 * matching objects, pinned lines, recent lines. Sheets draw the same order from the input upward.
 */
internal object PaletteRows {
    const val MAX_KINDS = 6
    const val MAX_OBJECTS = 8
    const val MAX_HISTORY = 5

    fun build(
        input: String,
        resolution: PaletteResolution,
        catalog: KindCatalog?,
        clusters: List<ClusterConfig>,
        history: PickerHistory,
        objects: List<ResourceRow>,
    ): List<PaletteRow> {
        val line = input.trim()
        val pins = history.favourites
        val preview = preview(line, resolution, catalog, clusters)
        val command = preview?.let { PaletteRow.Command(line, it, pinned = line in pins) }
        val choices = (resolution as? PaletteResolution.ChooseKind)?.let { choose ->
            val rest = rest(line)
            choose.choices.map { PaletteRow.Choice(it, (listOf(it) + rest).joinToString(" ")) }
        }.orEmpty()
        val resolvedKind = (preview as? Preview.GoTo)?.kind
        // An ambiguous word already lists its choices; completions would repeat them.
        val kinds = if (choices.isEmpty()) kindRows(line, catalog).filter { it.kind != resolvedKind } else emptyList()
        val search = (preview as? Preview.Search)?.text
        val objectRows = search?.let { text ->
            objects.filter { it.ref.name.contains(text, ignoreCase = true) }.take(MAX_OBJECTS).map {
                PaletteRow.Object(it.ref, it.health.state, it.health.reason)
            }
        }.orEmpty()
        fun matches(text: String) = line.isEmpty() || (text.contains(line, ignoreCase = true) && text != line)
        val pinRows = pins.filter(::matches).take(MAX_HISTORY).map { PaletteRow.Pin(it) }
        val recentRows = history.recents
            .filter { it !in pins && matches(it) }
            .take(MAX_HISTORY)
            .map { PaletteRow.Recent(it, pinned = false) }
        return listOfNotNull(command) + choices + kinds + objectRows + pinRows + recentRows
    }

    fun preview(line: String, resolution: PaletteResolution, catalog: KindCatalog?, clusters: List<ClusterConfig>): Preview? =
        when (resolution) {
            PaletteResolution.Empty -> null
            is PaletteResolution.ChangeContext -> {
                val change = resolution.change
                val cluster = change.cluster?.let { id -> clusters.firstOrNull { it.id == id } }?.let(::badge)
                val kind = change.kind
                when {
                    kind != null -> Preview.GoTo(
                        kind = kind,
                        plural = catalog?.find(kind)?.plural ?: kind.kind.lowercase(),
                        namespace = change.namespace,
                        cluster = cluster,
                        filter = resolution.filter,
                    )
                    cluster != null -> Preview.SwitchCluster(cluster)
                    change.namespace != null -> Preview.SwitchNamespace(change.namespace!!)
                    else -> null
                }
            }
            is PaletteResolution.ApplyFilter -> Preview.Filter(resolution.filter)
            is PaletteResolution.OpenPicker -> Preview.OpenPicker(slotOf(resolution.picker))
            is PaletteResolution.Navigate -> when (val target = resolution.target) {
                NavTarget.Home -> Preview.Open(Destination.HOME)
                NavTarget.Activity -> Preview.Open(Destination.ACTIVITY)
                NavTarget.Settings -> Preview.Open(Destination.SETTINGS)
                NavTarget.ImportCluster -> Preview.Open(Destination.ADD_CLUSTER)
                is NavTarget.Detail -> Preview.OpenDetail(target.ref)
                else -> Preview.Invalid(line)
            }
            is PaletteResolution.Search -> Preview.Search(resolution.text)
            is PaletteResolution.NotAvailable -> Preview.NotAvailable(firstWord(line), resolution.reason)
            is PaletteResolution.ChooseKind -> Preview.Choose(resolution.word)
            is PaletteResolution.Invalid -> Preview.Invalid(line)
        }

    /**
     * Kinds completing the first word while it is being typed: exact names first, then short-name prefixes, then
     * plural prefixes, then plurals containing the word. Reserved words (`ns`, `logs`) are commands, not kinds.
     */
    fun kindRows(line: String, catalog: KindCatalog?): List<PaletteRow.Kind> {
        if (catalog == null || line.isEmpty() || ' ' in line) return emptyList()
        val word = firstWord(line).lowercase()
        if (word.isEmpty() || word in PaletteParser.RESERVED_WORDS || !word.first().isLetter()) return emptyList()
        return catalog.preferred
            .mapNotNull { type -> rank(type, word)?.let { type to it } }
            .sortedWith(compareBy<Pair<ResourceType, Int>> { it.second }.thenBy { it.first.plural })
            .take(MAX_KINDS)
            .map { (type, _) ->
                PaletteRow.Kind(type.groupKind, type.plural, type.shortNames, type.group, qualifiedName(type))
            }
    }

    private fun rank(type: ResourceType, word: String): Int? {
        val shorts = type.shortNames.map { it.lowercase() }
        val kind = type.groupKind.kind.lowercase()
        return when {
            word in shorts || word == type.plural || word == kind -> 0
            shorts.any { it.startsWith(word) } -> 1
            type.plural.startsWith(word) || kind.startsWith(word) -> 2
            type.plural.contains(word) -> 3
            else -> null
        }
    }

    fun slotOf(picker: Picker): ContextSlot = when (picker) {
        Picker.CLUSTER -> ContextSlot.CLUSTER
        Picker.NAMESPACE -> ContextSlot.NAMESPACE
        Picker.KIND -> ContextSlot.KIND
    }

    /** `pods`, `deployments.apps`: always resolves to exactly this kind. */
    fun qualifiedName(type: ResourceType): String = if (type.group.isEmpty()) type.plural else "${type.plural}.${type.group}"

    private fun badge(config: ClusterConfig) = ClusterBadge(
        id = config.id,
        code = config.profile.code,
        name = config.name,
        environment = config.profile.environment,
        readOnly = config.profile.writePolicy == WritePolicy.WRITE_WINDOW,
        insecure = config.insecure,
    )

    private fun firstWord(line: String): String = line.removePrefix(":").trim().substringBefore(' ')

    private fun rest(line: String): List<String> = line.removePrefix(":").trim().split(' ').filter { it.isNotEmpty() }.drop(1)
}
