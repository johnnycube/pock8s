package io.github.johnnycube.pock8s.feature.detail.edit

/**
 * Finds the line of a field the server named in a 422 (`spec.template.spec.containers[0].image`) in the edited text, so
 * its message stands next to that line (M4-1 design 3.6). Block YAML only, by indentation: a key at the next deeper
 * level below its parent, an item by its position among the `- ` lines. A path it cannot follow (flow style, a key
 * with a dot, a list matched by key) gives null, and the message stands above the editor without a line.
 */
internal object YamlLocator {
    /** The 1-based line of [field] in [text], or null. */
    fun lineOf(text: String, field: String?): Int? {
        if (field.isNullOrBlank()) return null
        val steps = steps(field) ?: return null
        val lines = text.split('\n')
        var from = 0
        var to = lines.size
        var parentIndent = -1
        var found: Int? = null
        for (step in steps) {
            val match = when (step) {
                is Step.Key -> findKey(lines, from, to, parentIndent, step.name)
                is Step.Index -> findItem(lines, from, to, parentIndent, step.index)
            } ?: return found?.plus(1)
            found = match.first
            parentIndent = match.second
            from = match.first + if (step is Step.Index) 0 else 1
            to = blockEnd(lines, match.first, match.second)
        }
        return found?.plus(1)
    }

    private sealed interface Step {
        data class Key(val name: String) : Step

        data class Index(val index: Int) : Step
    }

    private fun steps(field: String): List<Step>? {
        val out = ArrayList<Step>()
        for (part in field.split('.')) {
            val name = part.substringBefore('[')
            if (name.isNotEmpty()) out += Step.Key(name)
            var rest = part.substring(name.length)
            while (rest.startsWith('[')) {
                val close = rest.indexOf(']')
                if (close < 0) return null
                out += Step.Index(rest.substring(1, close).toIntOrNull() ?: return null)
                rest = rest.substring(close + 1)
            }
            if (rest.isNotEmpty()) return null
        }
        return out
    }

    private fun indentOf(line: String): Int = line.length - line.trimStart(' ').length

    /** The key's line and the indent of its content, at the shallowest level deeper than [parent]. */
    private fun findKey(lines: List<String>, from: Int, to: Int, parent: Int, name: String): Pair<Int, Int>? {
        var level = -1
        for (index in from until to) {
            val line = lines[index]
            if (line.isBlank() || line.trimStart().startsWith('#')) continue
            var indent = indentOf(line)
            var body = line.trimStart(' ')
            // The first key of an item stands after its dash.
            while (body.startsWith("- ")) {
                indent += 2
                body = body.substring(2).trimStart(' ').also { indent += body.length - 2 - it.length }
            }
            if (indent <= parent) continue
            if (level < 0) level = indent
            if (indent != level) continue
            if (body.startsWith("$name:") || body.startsWith("\"$name\":") || body.startsWith("'$name':")) return index to indent
        }
        return null
    }

    /** The line of the [position]th `- ` item directly below [parent]. */
    private fun findItem(lines: List<String>, from: Int, to: Int, parent: Int, position: Int): Pair<Int, Int>? {
        var level = -1
        var count = 0
        for (index in from until to) {
            val line = lines[index]
            if (line.isBlank() || line.trimStart().startsWith('#')) continue
            val indent = indentOf(line)
            val body = line.trimStart(' ')
            if (indent < parent || !body.startsWith("-")) continue
            if (level < 0) level = indent
            if (indent != level) continue
            if (count == position) return index to indent
            count++
        }
        return null
    }

    /** The end (exclusive) of the block opened at [start]: the next line as shallow as [indent] that is not inside it. */
    private fun blockEnd(lines: List<String>, start: Int, indent: Int): Int {
        for (index in start + 1 until lines.size) {
            val line = lines[index]
            if (line.isBlank()) continue
            val lineIndent = indentOf(line)
            if (lineIndent < indent) return index
            // At the same indent, an item ends at the next item or key; a key's block holds the items of its list.
            if (lineIndent == indent && (lines[start].trimStart().startsWith("-") || !line.trimStart().startsWith("-"))) return index
        }
        return lines.size
    }
}
