package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.runtime.Immutable

/** What a span of a YAML line is, for highlighting. Plain scalars count as strings, as most editors show them. */
enum class YamlTokenKind { KEY, STRING, NUMBER, BOOLEAN, NULL, COMMENT, PUNCTUATION, META, TEXT }

/** A span `[start, end)` of [YamlLine.text]. */
@Immutable
data class YamlToken(val start: Int, val end: Int, val kind: YamlTokenKind)

@Immutable
data class YamlLine(val text: String, val indent: Int, val tokens: List<YamlToken>) {
    val isBlank: Boolean get() = text.isBlank()
}

/**
 * A YAML text split into highlighted lines with fold ranges, built once off the main thread (backlog M3-7: 5,000 lines
 * scroll smoothly). The viewer then only looks lines up by index.
 *
 * This is a highlighter, not a parser: the text comes from the cluster adapter as valid YAML, and every line must show
 * even if a construct is unusual. Folding follows indentation, plus the YAML habit of writing a sequence at the same
 * indent as its key.
 */
@Immutable
class YamlDocument internal constructor(
    val lines: List<YamlLine>,
    /** For each line the last line of its fold, or -1 when the line starts no fold. */
    private val foldEnds: IntArray,
) {
    val lineCount: Int get() = lines.size

    fun foldEnd(line: Int): Int? = foldEnds[line].takeIf { it >= 0 }

    fun isFoldable(line: Int): Boolean = foldEnds[line] >= 0

    /** Lines shown when the folds starting at [collapsed] are closed, in order. */
    fun visibleLines(collapsed: Set<Int>): IntArray {
        if (collapsed.isEmpty()) return IntArray(lines.size) { it }
        val visible = IntArray(lines.size)
        var count = 0
        var line = 0
        while (line < lines.size) {
            visible[count++] = line
            line = if (line in collapsed && foldEnds[line] >= 0) foldEnds[line] + 1 else line + 1
        }
        return visible.copyOf(count)
    }

    /** Fold starts that hide [line], so a search hit inside a closed fold can be revealed. */
    fun foldsHiding(
        line: Int,
        collapsed: Set<Int>,
    ): Set<Int> = collapsed.filterTo(HashSet()) { start -> start < line && line <= foldEnds[start] }

    /** Every fold start, for "collapse all". */
    fun foldStarts(): Set<Int> = foldEnds.indices.filterTo(HashSet()) { foldEnds[it] >= 0 }

    /** Lines containing [query], ignoring case. Every occurrence on a line counts once per line, in line order. */
    fun search(query: String): List<YamlMatch> {
        if (query.isEmpty()) return emptyList()
        val matches = ArrayList<YamlMatch>()
        lines.forEachIndexed { index, line ->
            var from = line.text.indexOf(query, ignoreCase = true)
            while (from >= 0) {
                matches += YamlMatch(index, from, from + query.length)
                from = line.text.indexOf(query, from + query.length, ignoreCase = true)
            }
        }
        return matches
    }

    companion object {
        fun parse(text: String): YamlDocument {
            val raw = text.removeSuffix("\n").split('\n').map { it.removeSuffix("\r") }
            val lines = YamlHighlighter.highlight(raw)
            return YamlDocument(lines, foldEnds(lines))
        }

        private fun foldEnds(lines: List<YamlLine>): IntArray {
            val ends = IntArray(lines.size) { -1 }
            for (index in lines.indices) {
                val line = lines[index]
                if (line.isBlank || line.tokens.firstOrNull()?.kind == YamlTokenKind.COMMENT) continue
                val keyHeader = line.text.trimEnd().endsWith(':')
                var last = index
                var next = index + 1
                while (next < lines.size) {
                    val candidate = lines[next]
                    if (candidate.isBlank) {
                        next++
                        continue
                    }
                    val sequenceUnderKey = keyHeader && candidate.indent == line.indent && candidate.text.trimStart().startsWith("-")
                    if (candidate.indent > line.indent || sequenceUnderKey) {
                        last = next
                        next++
                    } else {
                        break
                    }
                }
                if (last > index) ends[index] = last
            }
            return ends
        }
    }
}

@Immutable
data class YamlMatch(val line: Int, val start: Int, val end: Int)
