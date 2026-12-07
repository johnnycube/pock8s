package io.github.johnnycube.pock8s.domain.model

/**
 * Where a selector typed after `-l` ends, for a line split at spaces: the palette's words and the filter field's. A
 * selector without spaces is one word; one with spaces runs on while it is not complete, as `kubectl -l` reads a
 * quoted argument: inside parentheses, after a comma or an operator, and before a comma, an operator, a parenthesis or
 * the `in` or `notin` after a bare key. So `env in (prod, staging) shop` is a selector and a namespace.
 */
object SelectorWords {
    private const val OPERATOR_ENDS = ",=!<>("
    private const val CONTINUATIONS = ",=<>()"
    private val keywords = setOf("in", "notin")

    /** How many of [words], starting at [from], the selector takes: the first one always, if there is one. */
    fun span(words: List<String>, from: Int): Int {
        if (from >= words.size) return 0
        var end = from + 1
        var sofar = words[from]
        while (end < words.size && (unfinished(sofar, words[end - 1]) || continues(sofar, words[end]))) {
            sofar += " " + words[end]
            end++
        }
        return end - from
    }

    private fun unfinished(sofar: String, last: String): Boolean =
        sofar.count { it == '(' } > sofar.count { it == ')' } ||
            sofar.lastOrNull()?.let { it in OPERATOR_ENDS } == true ||
            (last in keywords && bareKey(sofar.dropLast(last.length)))

    private fun continues(sofar: String, next: String): Boolean {
        if (next.firstOrNull()?.let { it in CONTINUATIONS } == true || next.startsWith("!=")) return true
        val head = next.takeWhile { it != '(' }
        return head in keywords && bareKey(sofar)
    }

    /** The last requirement so far is a key without an operator, so `in` or `notin` may follow. */
    private fun bareKey(sofar: String): Boolean {
        val last = sofar.substringAfterLast(',').trim()
        return last.isNotEmpty() && last.none { it in "=!<>()" }
    }
}

/**
 * A filter line as the user typed it, in the list's filter field or after the palette's `/`: free [text] and at most
 * one `-l selector` anywhere in it. [selector] is null when the line has no `-l`; the text keeps its own spelling,
 * with one space where the selector was taken out.
 */
data class FilterLine(val text: String, val selector: LabelSelectorParse?) {
    companion object {
        private const val FLAG = "-l"

        fun hasSelector(line: String): Boolean = words(line).any { it.value == FLAG }

        fun parse(line: String): FilterLine {
            val words = words(line)
            val flag = words.indexOfFirst { it.value == FLAG }
            if (flag < 0) return FilterLine(line, null)
            val span = SelectorWords.span(words.map { it.value }, flag + 1)
            val selectorWords = words.subList(flag + 1, flag + 1 + span)
            val before = line.substring(0, words[flag].range.first).trimEnd()
            val after = line.substring(selectorWords.lastOrNull()?.let { it.range.last + 1 } ?: (words[flag].range.last + 1)).trimStart()
            val text = listOf(before, after).filter { it.isNotEmpty() }.joinToString(" ")
            val selector = when {
                words(after).any { it.value == FLAG } -> LabelSelectorParse.Invalid(SelectorProblem.MoreThanOne)
                selectorWords.isEmpty() -> LabelSelectorParse.Invalid(SelectorProblem.Empty)
                else -> LabelSelector.parse(line.substring(selectorWords.first().range.first, selectorWords.last().range.last + 1))
            }
            return FilterLine(text, selector)
        }

        private fun words(line: String): List<MatchResult> = Regex("\\S+").findAll(line).toList()
    }
}
