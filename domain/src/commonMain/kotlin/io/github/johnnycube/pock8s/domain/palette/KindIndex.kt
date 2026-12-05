package io.github.johnnycube.pock8s.domain.palette

import io.github.johnnycube.pock8s.domain.model.GroupKind

/**
 * One kind the palette can go to. [shortNames] come from discovery, [aliases] from descriptors and the
 * user. Both are only shortcuts; the qualified `plural.group` always works.
 */
data class KindEntry(
    val target: GroupKind,
    val plural: String,
    val shortNames: Set<String> = emptySet(),
    val aliases: Set<String> = emptySet(),
) {
    /** What the user types to pick exactly this kind, for example `certificates.cert-manager.io`. */
    val qualifiedName: String get() = if (target.isCore) plural else "$plural.${target.group}"
}

sealed interface KindResolution {
    /** [shadowed] lists other kinds with the same name, so the UI can say what `po` did not mean. */
    data class Resolved(val entry: KindEntry, val shadowed: List<KindEntry> = emptyList()) : KindResolution

    /** Several non-core kinds share the name. The palette asks; it never guesses. */
    data class Ambiguous(val candidates: List<KindEntry>) : KindResolution {
        val choices: List<String> get() = candidates.map { it.qualifiedName }
    }

    data object Unknown : KindResolution
}

/**
 * Resolves palette words to kinds.
 *
 * A CRD or an imported alias must not be able to take over a core name: `po` from a CRD would otherwise
 * send a pinned `po` command, or muscle memory, to a different kind. So the core group wins every clash.
 * Among non-core kinds a clash is reported as [KindResolution.Ambiguous]. Aliases that are palette
 * [reserved words][PaletteParser.RESERVED_WORDS] are dropped and listed in [rejectedAliases], so nothing
 * is hidden silently.
 */
class KindIndex(entries: List<KindEntry>) {
    private val byName: Map<String, List<KindEntry>>

    val rejectedAliases: List<Pair<String, KindEntry>>

    init {
        val names = LinkedHashMap<String, MutableList<KindEntry>>()
        val rejected = mutableListOf<Pair<String, KindEntry>>()
        for (entry in entries) {
            val own = buildSet {
                add(entry.plural.lowercase())
                add(entry.target.kind.lowercase())
                add(entry.qualifiedName.lowercase())
                add("${entry.target.kind.lowercase()}.${entry.target.group}".removeSuffix("."))
                entry.shortNames.forEach { short ->
                    add(short.lowercase())
                    if (!entry.target.isCore) add("${short.lowercase()}.${entry.target.group}")
                }
                entry.aliases.forEach { alias ->
                    if (alias.lowercase() in PaletteParser.RESERVED_WORDS) rejected += alias to entry else add(alias.lowercase())
                }
            }
            own.forEach { name -> names.getOrPut(name) { mutableListOf() } += entry }
        }
        byName = names
        rejectedAliases = rejected
    }

    fun resolve(word: String): KindResolution {
        val candidates = byName[word.trim().lowercase()].orEmpty()
        if (candidates.isEmpty()) return KindResolution.Unknown
        if (candidates.size == 1) return KindResolution.Resolved(candidates.single())
        val core = candidates.firstOrNull { it.target.isCore }
            ?: return KindResolution.Ambiguous(candidates.sortedBy { it.qualifiedName })
        return KindResolution.Resolved(core, shadowed = candidates - core)
    }

    fun isKind(word: String): Boolean = resolve(word) != KindResolution.Unknown
}

/**
 * A palette string the user pinned, optionally bound to a hardware hotkey.
 *
 * It stores text only, never a resolved target, a decision or a permit. Every run parses the text again
 * and sends verbs through `ActionGuard` exactly like typed input, so a hotkey is never a confirmation.
 */
data class PinnedCommand(val name: String, val text: String, val hotkey: String? = null) {
    fun parse(parser: PaletteParser): PaletteCommand = parser.parse(text)
}
