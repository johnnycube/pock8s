package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.palette.GrammarPart
import io.github.johnnycube.pock8s.domain.palette.KindIndex
import io.github.johnnycube.pock8s.domain.palette.KindResolution
import io.github.johnnycube.pock8s.domain.palette.KindScope
import io.github.johnnycube.pock8s.domain.palette.MatchTier
import io.github.johnnycube.pock8s.domain.palette.PaletteEdit
import io.github.johnnycube.pock8s.domain.palette.PaletteParser
import io.github.johnnycube.pock8s.domain.palette.PaletteSlot
import io.github.johnnycube.pock8s.domain.palette.PaletteSlots
import io.github.johnnycube.pock8s.domain.palette.PaletteToken
import io.github.johnnycube.pock8s.domain.palette.TextMatch
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.usecase.kindIndex
import io.github.johnnycube.pock8s.domain.usecase.resolveName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** One palette line to suggest for: the text, where the caret is, and what the palette sees. */
data class SuggestionRequest(val input: String, val caret: Int, val context: PaletteContext)

enum class SuggestionStatus {
    READY,

    /** The namespace list has not arrived yet. Remembered names are offered meanwhile. */
    LOADING,

    /** Listing namespaces is forbidden. The kubeconfig namespace, remembered names and free text still work. */
    FORBIDDEN,

    /** The cluster could not be asked: unreachable, login needed, vault locked. The same fallback as [FORBIDDEN]. */
    UNAVAILABLE,
}

/** One suggestion for the caret's slot. */
sealed interface PaletteSuggestion {
    /** What long-press, the insert arrow and Tab make of the input. Null for a suggestion that only acts. */
    val edit: PaletteEdit?

    /**
     * The characters [edit] adds after the caret, shown as ghost text. Null unless the caret is at the end of its word
     * and the completion extends what was typed.
     */
    val ghost: String?

    /** [word] is the shortest name that resolves to exactly this kind on this cluster; qualified when shorter ones clash. */
    data class Kind(
        val type: ResourceType,
        val word: String,
        val match: TextMatch?,
        override val edit: PaletteEdit,
        override val ghost: String?,
    ) : PaletteSuggestion

    data class Namespace(
        val name: String,
        val match: TextMatch,
        val current: Boolean,
        override val edit: PaletteEdit,
        override val ghost: String?,
    ) : PaletteSuggestion

    /** `-A`, offered in every namespace slot. [match] is null when the typed word is a name, not an option. */
    data class AllNamespaces(
        val match: TextMatch?,
        val current: Boolean,
        override val edit: PaletteEdit,
        override val ghost: String?,
    ) : PaletteSuggestion

    data class Cluster(
        val cluster: ClusterConfig,
        val nameMatch: TextMatch?,
        val codeMatch: TextMatch?,
        val active: Boolean,
        override val edit: PaletteEdit,
        override val ghost: String?,
    ) : PaletteSuggestion

    /** Inserts the token that starts [part]: `@`, `/` or `-l`. */
    data class Grammar(val part: GrammarPart, override val edit: PaletteEdit) : PaletteSuggestion {
        override val ghost: String? get() = null
    }

    /** Goes to [line] (the line without the namespace word), then opens the full namespace picker. */
    data class NamespacePicker(val line: String) : PaletteSuggestion {
        override val edit: PaletteEdit? get() = null
        override val ghost: String? get() = null
    }
}

/**
 * Suggestions for one state of the line. [input] and [caret] say which state, so a consumer never applies an edit to
 * a newer line than the one it was made for.
 */
data class PaletteSuggestions(
    val input: String = "",
    val caret: Int = 0,
    val slot: PaletteSlot = PaletteSlot.None,
    val items: List<PaletteSuggestion> = emptyList(),
    val status: SuggestionStatus = SuggestionStatus.READY,
    /** What Tab takes when no suggestion is highlighted: the best match, or a space after a complete kind. */
    val accept: PaletteEdit? = null,
    /** Ghost text of [accept]. */
    val ghost: String? = null,
    /**
     * The line with the best match filled in, when that match is sure enough for Enter: a partial namespace from the
     * cluster's own list, a partial context. Null runs the line as typed: in the kind slot plain text is a search, and
     * where namespaces are not listed a typed name is the only truth there is.
     */
    val topHit: String? = null,
) {
    companion object {
        const val MAX_KINDS: Int = 6
        const val MAX_NAMESPACES: Int = 8
        const val MAX_CLUSTERS: Int = 8

        /** Ranks suggestions for [request]. Pure; [namespaces] is the target cluster's listing, null while unknown. */
        fun of(request: SuggestionRequest, namespaces: NamespaceChoices? = null): PaletteSuggestions {
            val catalog = request.context.catalog
            val index = catalog?.kindIndex(request.context.aliases)
            val slot = slotOf(request, catalog, index)
            val base = PaletteSuggestions(request.input, request.caret, slot)
            return when (slot) {
                is PaletteSlot.Kind -> kinds(base, slot, catalog, index)
                is PaletteSlot.Namespace -> namespaces(base, slot, namespaces, target(slot, request.context) != null)
                is PaletteSlot.Context -> clusters(base, slot, request.context)
                is PaletteSlot.Next -> base.copy(
                    items = slot.parts.map { part ->
                        // `@` and `/` run straight into the name or the filter text; `-l` takes a separate word.
                        val edit = PaletteSlots.replace(request.input, slot.token, part.token, space = part == GrammarPart.SELECTOR)
                        PaletteSuggestion.Grammar(part, edit)
                    },
                )
                PaletteSlot.None -> base
            }
        }

        internal fun slotOf(
            request: SuggestionRequest,
            catalog: KindCatalog? = request.context.catalog,
            index: KindIndex? = catalog?.kindIndex(request.context.aliases),
        ): PaletteSlot = PaletteSlots.at(request.input, request.caret) { word -> kindScope(word, catalog, index) }

        /** The cluster whose namespaces a namespace slot offers: the line's `@context`, else the active one. */
        internal fun target(slot: PaletteSlot.Namespace, context: PaletteContext): ClusterConfig? =
            if (slot.context != null) context.clusters.byNameOrCode(slot.context) else context.browse?.cluster

        private fun kindScope(word: String, catalog: KindCatalog?, index: KindIndex?): KindScope? {
            if (catalog == null || index == null) return null
            return when (val resolved = catalog.resolveName(word, index)) {
                is Outcome.Success -> if (resolved.value.namespaced) KindScope.NAMESPACED else KindScope.CLUSTER
                // Several groups share the word; the palette asks which, and most kinds live in namespaces.
                is Outcome.Failure -> if (resolved.failure is KubeFailure.AmbiguousKind) KindScope.NAMESPACED else null
            }
        }

        /**
         * Kinds completing the first word: exact names first, then short-name prefixes, then plural prefixes, then
         * plurals containing the word. Reserved words (`ns`, `logs`) are commands, not kinds. The kind the word already
         * names is left out; Tab then only adds the space that moves on to the namespace.
         */
        private fun kinds(base: PaletteSuggestions, slot: PaletteSlot.Kind, catalog: KindCatalog?, index: KindIndex?): PaletteSuggestions {
            val typed = slot.token.text
            val query = typed.lowercase()
            if (catalog == null || index == null || query.isEmpty() || query in PaletteParser.RESERVED_WORDS || !query.first().isLetter()) {
                return base
            }
            val resolution = index.resolve(query)
            if (resolution is KindResolution.Ambiguous) return base
            val exact = (resolution as? KindResolution.Resolved)?.entry?.target
            val items = catalog.preferred
                .filter { it.groupKind != exact }
                .mapNotNull { type -> rank(type, query)?.let { type to it } }
                .sortedWith(compareBy<Pair<ResourceType, Int>> { it.second }.thenBy { it.first.plural })
                .take(MAX_KINDS)
                .map { (type, _) ->
                    val word = kindWord(type, query, index)
                    PaletteSuggestion.Kind(
                        type = type,
                        word = word,
                        match = TextMatch.of(query, type.plural)?.takeIf { it.tier != MatchTier.FUZZY },
                        edit = PaletteSlots.replace(base.input, slot.token, word),
                        ghost = ghost(word, slot.token, base.caret),
                    )
                }
            if (exact != null) return base.copy(items = items, accept = PaletteSlots.replace(base.input, slot.token, typed))
            return base.copy(items = items, accept = items.firstOrNull()?.edit, ghost = items.firstOrNull()?.ghost)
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

        /** A name that extends what was typed, so the ghost text reads on, and that names only this kind. */
        private fun kindWord(type: ResourceType, query: String, index: KindIndex): String {
            val names = listOf(type.plural, type.groupKind.kind.lowercase()) + type.shortNames.map { it.lowercase() }
            val candidates = names.filter { it.startsWith(query) } + type.plural
            return candidates.firstOrNull { name ->
                val resolved = index.resolve(name)
                resolved is KindResolution.Resolved && resolved.entry.target == type.groupKind
            } ?: if (type.group.isEmpty()) type.plural else "${type.plural}.${type.group}"
        }

        private fun namespaces(
            base: PaletteSuggestions,
            slot: PaletteSlot.Namespace,
            choices: NamespaceChoices?,
            targetKnown: Boolean,
        ): PaletteSuggestions {
            val query = slot.query
            val status = when {
                !targetKnown -> SuggestionStatus.READY
                choices == null -> SuggestionStatus.LOADING
                else -> statusOf(choices)
            }
            val current = (choices?.current as? NamespaceScope.Named)?.name
            val recents = choices?.recents.orEmpty()
            val favourites = choices?.favourites.orEmpty()
            fun priority(name: String): Int = when {
                name == current -> 0
                name in recents -> 1 + recents.indexOf(name)
                name in favourites -> RANK_FAVOURITES + favourites.indexOf(name)
                else -> RANK_OTHERS
            }
            val option = query.startsWith("-")
            val named = if (option) {
                emptyList()
            } else {
                choices?.names.orEmpty().distinct()
                    .mapNotNull { name -> TextMatch.of(query, name)?.let { name to it } }
                    .sortedWith(
                        compareBy<Pair<String, TextMatch>> { it.second.tier }
                            .thenBy { priority(it.first) }
                            .thenBy { it.second.score }
                            .thenBy { it.first },
                    )
                    .take(MAX_NAMESPACES)
                    .map { (name, match) ->
                        PaletteSuggestion.Namespace(
                            name = name,
                            match = match,
                            current = name == current,
                            edit = PaletteSlots.replace(base.input, slot.token, name),
                            ghost = ghost(name, slot.token, base.caret),
                        )
                    }
            }
            val all = PaletteSuggestion.AllNamespaces(
                match = if (option) TextMatch.of(query, ALL) else null,
                current = choices?.current == NamespaceScope.All,
                edit = PaletteSlots.replace(base.input, slot.token, ALL),
                ghost = if (option) ghost(ALL, slot.token, base.caret) else null,
            )
            val picker = if (targetKnown) {
                PaletteSuggestion.NamespacePicker(PaletteSlots.tokens(base.input).filter { it != slot.token }.joinToString(" ") { it.text })
            } else {
                null
            }
            val items = named + all + listOfNotNull(picker)
            // A lone `-` is `ns -`, the previous namespace; it must never turn into `-A` on Enter.
            val best = items.firstOrNull { it is PaletteSuggestion.Namespace || (it as? PaletteSuggestion.AllNamespaces)?.match != null }
                ?.takeIf { query.isNotEmpty() && query != "-" }
            return base.copy(
                items = items,
                status = status,
                accept = best?.edit,
                ghost = best?.ghost,
                topHit = best?.edit?.line?.takeIf { status == SuggestionStatus.READY && targetKnown },
            )
        }

        private fun statusOf(choices: NamespaceChoices): SuggestionStatus = when {
            choices.source == NamespaceSource.LISTED -> SuggestionStatus.READY
            choices.failure is KubeFailure.Forbidden -> SuggestionStatus.FORBIDDEN
            choices.failure != null -> SuggestionStatus.UNAVAILABLE
            // Syncing again with the last list on screen.
            choices.source == NamespaceSource.STALE -> SuggestionStatus.READY
            else -> SuggestionStatus.LOADING
        }

        /**
         * Clusters by name and by code. The word inserted is the name when the grammar can carry it (no whitespace) and
         * it finds this cluster again, else the code; a cluster neither reaches is left out rather than mistyped.
         */
        private fun clusters(base: PaletteSuggestions, slot: PaletteSlot.Context, context: PaletteContext): PaletteSuggestions {
            val query = slot.query
            // `ctx -` is the previous cluster.
            if (query == "-") return base
            val sigil = if (slot.sigil) "@" else ""
            val items = context.clusters
                .mapNotNull { config ->
                    val name = clusterWord(config, context.clusters) ?: return@mapNotNull null
                    val nameMatch = TextMatch.of(query, config.name)
                    val codeMatch = TextMatch.of(query, config.profile.code)?.takeIf { it.tier == MatchTier.PREFIX }
                    val tier = listOfNotNull(nameMatch?.tier, codeMatch?.tier).minOrNull() ?: return@mapNotNull null
                    val word = sigil + name
                    tier to PaletteSuggestion.Cluster(
                        cluster = config,
                        nameMatch = nameMatch,
                        codeMatch = codeMatch?.takeIf { query.isNotEmpty() },
                        active = config.id == context.browse?.cluster?.id,
                        edit = PaletteSlots.replace(base.input, slot.token, word),
                        ghost = ghost(word, slot.token, base.caret),
                    )
                }
                .sortedBy { it.first }
                .take(MAX_CLUSTERS)
                .map { it.second }
            val best = items.firstOrNull()?.takeIf { query.isNotEmpty() }
            return base.copy(items = items, accept = best?.edit, ghost = best?.ghost, topHit = best?.edit?.line)
        }

        private fun clusterWord(config: ClusterConfig, clusters: List<ClusterConfig>): String? = listOf(config.name, config.profile.code)
            .firstOrNull { word -> word.isNotEmpty() && word.none { it.isWhitespace() } && clusters.byNameOrCode(word)?.id == config.id }

        private fun ghost(word: String, token: PaletteToken, caret: Int): String? =
            if (caret == token.end && word.length > token.text.length && word.startsWith(token.text, ignoreCase = true)) {
                word.substring(token.text.length)
            } else {
                null
            }

        private const val ALL = "-A"
        private const val RANK_FAVOURITES = 1_000
        private const val RANK_OTHERS = 2_000
    }
}

/**
 * Suggestions for the palette's caret slot (spec, "Command palette"): kinds, namespaces of the target cluster, clusters,
 * and the grammar parts that may follow.
 *
 * Takes the line as a flow, because the namespace listing must not restart on every keystroke: it is observed once
 * per target cluster while the caret is in a namespace slot, and each keystroke only ranks it again. The listing is
 * [ObserveNamespaces], so forbidden and unreachable clusters fall back to the kubeconfig namespace, the current and
 * remembered ones, exactly as the namespace picker does.
 */
@Inject
class ObservePaletteSuggestions(sessions: ClusterSessions, clusters: ClusterRepository, navigation: NavigationStateStore) {
    private val namespaces = ObserveNamespaces(sessions, clusters, navigation)

    operator fun invoke(requests: Flow<SuggestionRequest>): Flow<PaletteSuggestions> = channelFlow {
        val analysed = requests.map { request -> request to listingOf(request) }.stateIn(this)
        analysed.map { it.second }.distinctUntilChanged().collectLatest { listing ->
            // Null first, so the slot's own rows (`-A`, the picker) show at once instead of the previous slot's.
            val choices: Flow<NamespaceChoices?> = if (listing == null) {
                flowOf(null)
            } else {
                flow {
                    emit(null)
                    emitAll(namespaces(listing))
                }
            }
            combine(analysed.filter { it.second == listing }, choices) { (request, _), namespaces ->
                PaletteSuggestions.of(request, namespaces)
            }.collect { send(it) }
        }
    }

    private fun listingOf(request: SuggestionRequest): ClusterId? =
        (PaletteSuggestions.slotOf(request) as? PaletteSlot.Namespace)?.let { PaletteSuggestions.target(it, request.context)?.id }
}
