package io.github.johnnycube.pock8s.domain.palette

import io.github.johnnycube.pock8s.domain.model.SelectorWords

/** A whitespace-separated word of palette input. [end] is exclusive. An empty token stands for a caret between words. */
data class PaletteToken(val text: String, val start: Int, val end: Int)

/** Whether a kind lives in namespaces. After a cluster-scoped kind there is no namespace to complete. */
enum class KindScope { NAMESPACED, CLUSTER }

/** Parts that may follow a complete namespace, each with the token that starts it. */
enum class GrammarPart(val token: String) {
    CONTEXT("@"),
    FILTER("/"),
    SELECTOR("-l"),
}

/** Input after accepting a completion, with the caret where typing continues. */
data class PaletteEdit(val text: String, val caret: Int) {
    /** The line a tap on the suggestion runs: the edit without the space left for the next word. */
    val line: String get() = text.trim()
}

/**
 * The part of the grammar the caret is in, and what it holds so far. The palette suggests for the slot and replaces its
 * [token] when a suggestion is accepted; it never parses the line itself.
 */
sealed interface PaletteSlot {
    val token: PaletteToken?

    /** The first word: a kind, an alias, a reserved word or search text. */
    data class Kind(override val token: PaletteToken) : PaletteSlot

    /**
     * A namespace for [kind], or the argument of `ns` when [kind] is null. [context] is the `@context` the line names
     * elsewhere, before or after the caret; the namespaces come from that cluster.
     */
    data class Namespace(override val token: PaletteToken, val kind: String?, val context: String?) : PaletteSlot {
        val query: String get() = token.text
    }

    /** `@context` after a kind, or the argument of `ctx` with or without the `@`. */
    data class Context(override val token: PaletteToken, val kind: String?) : PaletteSlot {
        val sigil: Boolean get() = token.text.startsWith("@")
        val query: String get() = token.text.removePrefix("@")
    }

    /** An empty word after a complete namespace, or after a cluster-scoped kind: the parts not given yet. */
    data class Next(override val token: PaletteToken, val parts: List<GrammarPart>) : PaletteSlot

    /** Filter text, a label selector, a verb argument, search text, or a slot the line already fills. */
    data object None : PaletteSlot {
        override val token: PaletteToken? get() = null
    }
}

/**
 * Which slot the caret is in. Pure, and kept beside [PaletteParser] because both read the same grammar:
 *
 *     <kind-or-alias> [namespace | -A] [@context] [-l selector] [/filter]
 *
 * The rules, in the order they apply:
 * - A leading `:` is dropped, as the parser drops it.
 * - A word starting with `/` begins the filter and takes the rest of the line, so a caret at or after it is in [PaletteSlot.None].
 * - The caret's word is the one it touches, at its start, inside or at its end. A caret between words gets an empty word.
 * - The first word is the [PaletteSlot.Kind] slot.
 * - After `ns` or `namespace` the second word is a namespace; after `ctx` or `context` it is a context. Later words and
 *   every word after another reserved word (the verbs, `home`, `pf` and the rest) are [PaletteSlot.None].
 * - After a word that is not a kind (search text) every slot is [PaletteSlot.None].
 * - After a kind: a word starting with `@` is the context slot unless another word names a context; the words after
 *   `-l` are a selector, as many as [SelectorWords] gives it; `-`, `-A` and the beginning of `--all-namespaces` are
 *   the namespace slot; any other word is the
 *   namespace slot unless another word gives the namespace or the kind is cluster-scoped. An empty word where the
 *   namespace is given (or not taken) is [PaletteSlot.Next] with the parts still missing.
 */
object PaletteSlots {
    private val allNamespaces = listOf("-A", "--all-namespaces")

    /** The words of [input], a leading `:` dropped from the first one. */
    fun tokens(input: String): List<PaletteToken> {
        val words = mutableListOf<PaletteToken>()
        var index = 0
        while (index < input.length) {
            if (input[index].isWhitespace()) {
                index++
                continue
            }
            val start = index
            while (index < input.length && !input[index].isWhitespace()) index++
            words += PaletteToken(input.substring(start, index), start, index)
        }
        val first = words.firstOrNull()
        if (first != null && first.text.startsWith(":")) {
            val rest = PaletteToken(first.text.substring(1), first.start + 1, first.end)
            if (rest.text.isEmpty()) words.removeAt(0) else words[0] = rest
        }
        return words
    }

    /** [kindScope] answers for a lowercased first word; null means it is not a kind. */
    fun at(input: String, caret: Int, kindScope: (String) -> KindScope?): PaletteSlot {
        val position = caret.coerceIn(0, input.length)
        var words = tokens(input)
        val filterAt = words.indexOfFirst { it.text.startsWith("/") }
        val filterGiven = filterAt >= 0
        if (filterGiven) {
            if (position >= words[filterAt].start) return PaletteSlot.None
            words = words.subList(0, filterAt)
        }
        var index = words.indexOfFirst { position in it.start..it.end }
        if (index < 0) {
            index = words.count { it.end < position }
            words = words.toMutableList().apply { add(index, PaletteToken("", position, position)) }
        }
        val token = words[index]
        if (index == 0) return PaletteSlot.Kind(token)

        val first = words[0].text.lowercase()
        when (first) {
            "ctx", "context" -> return if (index == 1) PaletteSlot.Context(token, kind = null) else PaletteSlot.None
            "ns", "namespace" -> return if (index == 1) PaletteSlot.Namespace(token, kind = null, context = null) else PaletteSlot.None
        }
        if (first in PaletteParser.RESERVED_WORDS) return PaletteSlot.None
        val scope = kindScope(first) ?: return PaletteSlot.None

        var namespaceGiven = scope == KindScope.CLUSTER
        var contextGiven = false
        var context: String? = null
        var selectorGiven = false
        var other = 1
        while (other < words.size) {
            val word = words[other].text
            if (other != index) {
                when {
                    word == "-l" -> {
                        selectorGiven = true
                        // At least the word after `-l`, even an empty one at the caret: a selector is typed there.
                        val span = maxOf(1, SelectorWords.span(words.map { it.text }, other + 1))
                        if (index in other + 1..other + span) return PaletteSlot.None
                        other += span
                    }
                    word in allNamespaces -> namespaceGiven = true
                    word.startsWith("@") -> {
                        contextGiven = true
                        if (word.length > 1) context = word.substring(1)
                    }
                    // An unknown option; the parser reports it.
                    word.startsWith("-") -> Unit
                    else -> namespaceGiven = true
                }
            }
            other++
        }

        val text = token.text
        return when {
            text == "-l" -> PaletteSlot.None
            text.startsWith("@") -> if (contextGiven) PaletteSlot.None else PaletteSlot.Context(token, kind = first)
            text.startsWith("-") -> when {
                namespaceGiven || allNamespaces.none { it.startsWith(text) } -> PaletteSlot.None
                else -> PaletteSlot.Namespace(token, first, context)
            }
            !namespaceGiven -> PaletteSlot.Namespace(token, first, context)
            text.isEmpty() -> next(token, contextGiven, filterGiven, selectorGiven)
            else -> PaletteSlot.None
        }
    }

    /**
     * Replaces [token] in [input] with [word]. With [space] one space follows the word, reusing one that is there, and
     * the caret goes after it, ready for the next word; without, the caret stays right after [word] (`@`, `/`).
     */
    fun replace(input: String, token: PaletteToken, word: String, space: Boolean = true): PaletteEdit {
        val before = input.substring(0, token.start.coerceIn(0, input.length))
        val after = input.substring(token.end.coerceIn(before.length, input.length))
        if (!space) return PaletteEdit(before + word + after, before.length + word.length)
        val gap = if (after.firstOrNull()?.isWhitespace() == true) "" else " "
        return PaletteEdit(before + word + gap + after, before.length + word.length + 1)
    }

    /** A selector and a text filter go together; the text filter takes the rest of the line, so it comes last. */
    private fun next(token: PaletteToken, contextGiven: Boolean, filterGiven: Boolean, selectorGiven: Boolean): PaletteSlot {
        val parts = buildList {
            if (!contextGiven) add(GrammarPart.CONTEXT)
            if (!filterGiven) {
                add(GrammarPart.FILTER)
                if (!selectorGiven) add(GrammarPart.SELECTOR)
            }
        }
        return if (parts.isEmpty()) PaletteSlot.None else PaletteSlot.Next(token, parts)
    }
}
