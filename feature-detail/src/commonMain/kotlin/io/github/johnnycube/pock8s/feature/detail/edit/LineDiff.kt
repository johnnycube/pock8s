package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ObjectPath

/**
 * The text of a masked object for the line diff (M4-1 design 3.7): block YAML, one value per line, with the noise left
 * out that the change list leaves out too (managed fields, resource version, generation, status behind a subresource).
 * A masked value is drawn by [masked] from its length alone, never its value; two masked values of the same length
 * read the same, so a value changed at the same length shows in the change list (by its fingerprint), not here.
 */
internal object TreeText {
    fun lines(content: FieldNode.Fields, noise: Noise, masked: (Int?) -> String): List<String> {
        val out = ArrayList<String>()
        fields(content, ObjectPath(emptyList()), 0, noise, masked, out)
        return out
    }

    private fun fields(
        node: FieldNode.Fields,
        path: ObjectPath,
        indent: Int,
        noise: Noise,
        masked: (Int?) -> String,
        out: MutableList<String>,
    ) {
        for (field in node.entries) {
            val at = path + ObjectPath.Step.Key(field.name)
            if (noise.covers(at)) continue
            entry(key(field.name), field.value, at, indent, noise, masked, out)
        }
    }

    private fun entry(
        head: String,
        value: FieldNode,
        path: ObjectPath,
        indent: Int,
        noise: Noise,
        masked: (Int?) -> String,
        out: MutableList<String>,
    ) {
        val pad = " ".repeat(indent)
        when (value) {
            is FieldNode.Fields -> if (value.entries.isEmpty()) {
                out += "$pad$head: {}"
            } else {
                out += "$pad$head:"
                fields(value, path, indent + 2, noise, masked, out)
            }
            is FieldNode.Items -> if (value.values.isEmpty()) {
                out += "$pad$head: []"
            } else {
                out += "$pad$head:"
                items(value, path, indent, noise, masked, out)
            }
            else -> out += "$pad$head: ${scalar(value, masked)}"
        }
    }

    private fun items(
        node: FieldNode.Items,
        path: ObjectPath,
        indent: Int,
        noise: Noise,
        masked: (Int?) -> String,
        out: MutableList<String>,
    ) {
        val pad = " ".repeat(indent)
        node.values.forEachIndexed { index, item ->
            val at = path + ObjectPath.Step.Index(index)
            when (item) {
                is FieldNode.Fields -> {
                    val start = out.size
                    fields(item, at, indent + 2, noise, masked, out)
                    if (out.size == start) {
                        out += "$pad- {}"
                    } else {
                        out[start] = "$pad- " + out[start].substring(indent + 2)
                    }
                }
                is FieldNode.Items -> {
                    out += "$pad-"
                    items(item, at, indent + 2, noise, masked, out)
                }
                else -> out += "$pad- ${scalar(item, masked)}"
            }
        }
    }

    private fun key(name: String): String = if (PLAIN.matches(name)) name else quote(name)

    private fun scalar(value: FieldNode, masked: (Int?) -> String): String = when (value) {
        is FieldNode.Text -> {
            val text = value.value
            if (PLAIN.matches(text) && text !in RESERVED && !NUMBER.matches(text)) text else quote(text)
        }
        is FieldNode.Numeric -> value.literal
        is FieldNode.Bool -> value.value.toString()
        FieldNode.Null -> "null"
        is FieldNode.Masked -> masked(value.length)
        is FieldNode.Fields -> "{}"
        is FieldNode.Items -> "[]"
    }

    private fun quote(text: String): String = buildString {
        append('"')
        for (char in text) {
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\t' -> append("\\t")
                '\r' -> append("\\r")
                else -> append(char)
            }
        }
        append('"')
    }

    private val PLAIN = Regex("[A-Za-z0-9_./@$-][^:#\\n\\r\\t\"'\\\\]*(?<! )")
    private val NUMBER = Regex("[-+]?(\\.?[0-9].*|0x.*|\\.inf|\\.nan)", RegexOption.IGNORE_CASE)
    private val RESERVED = setOf(
        "true", "false", "null", "yes", "no", "on", "off", "y", "n", "~", "True", "False", "Null", "NULL", "TRUE", "FALSE",
    )
}

/** One line of a line diff: in both texts, only in the old one, only in the new one, or a run of equal lines folded away. */
@Immutable
sealed interface DiffLine {
    data class Same(val old: Int, val new: Int, val text: String) : DiffLine

    data class Removed(val old: Int, val text: String) : DiffLine

    data class Added(val new: Int, val text: String) : DiffLine

    data class Skipped(val count: Int) : DiffLine
}

/** One row of the side-by-side diff: the old line on the left, the new one on the right, either missing. */
@Immutable
data class SideBySide(val left: DiffLine?, val right: DiffLine?)

/**
 * A Myers diff of two texts' lines (M4-1 design 3.7): the shortest edit script, as `diff -u` makes it. The common start
 * and end are cut off first, so the usual edit of a few lines costs little, and a difference larger than [MAX_EDITS]
 * shows as the whole middle removed and added, which keeps time and memory bounded on two unrelated texts.
 */
internal object LineDiff {
    const val MAX_EDITS = 1_000
    const val CONTEXT = 3

    fun of(old: List<String>, new: List<String>): List<DiffLine> {
        var prefix = 0
        while (prefix < old.size && prefix < new.size && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < old.size - prefix && suffix < new.size - prefix && old[old.size - 1 - suffix] == new[new.size - 1 - suffix]) {
            suffix++
        }
        val out = ArrayList<DiffLine>(old.size + new.size)
        for (index in 0 until prefix) out += DiffLine.Same(index, index, old[index])
        middle(old.subList(prefix, old.size - suffix), new.subList(prefix, new.size - suffix), prefix, prefix, out)
        for (index in 0 until suffix) {
            val o = old.size - suffix + index
            val n = new.size - suffix + index
            out += DiffLine.Same(o, n, old[o])
        }
        return out
    }

    private fun middle(a: List<String>, b: List<String>, oldStart: Int, newStart: Int, out: MutableList<DiffLine>) {
        val script = myers(a, b)
        if (script == null) {
            a.forEachIndexed { index, text -> out += DiffLine.Removed(oldStart + index, text) }
            b.forEachIndexed { index, text -> out += DiffLine.Added(newStart + index, text) }
            return
        }
        script.forEach { (kind, x, y) ->
            out += when (kind) {
                SAME -> DiffLine.Same(oldStart + x, newStart + y, a[x])
                REMOVED -> DiffLine.Removed(oldStart + x, a[x])
                else -> DiffLine.Added(newStart + y, b[y])
            }
        }
    }

    private const val SAME = 0
    private const val REMOVED = 1
    private const val ADDED = 2

    /** The edit script as (kind, old index, new index), or null beyond [MAX_EDITS]. */
    private fun myers(a: List<String>, b: List<String>): List<Triple<Int, Int, Int>>? {
        val n = a.size
        val m = b.size
        val max = n + m
        if (max == 0) return emptyList()
        val limit = minOf(max, MAX_EDITS)
        val offset = limit + 1
        val v = IntArray(2 * limit + 3)
        val trace = ArrayList<IntArray>()
        var found = -1
        for (d in 0..limit) {
            // The frontier before round d, from diagonal -d-1 to d+1: all that the walk back reads of it.
            trace += v.copyOfRange(offset - d - 1, offset + d + 2)
            var k = -d
            while (k <= d) {
                var x = if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) v[offset + k + 1] else v[offset + k - 1] + 1
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) {
                    x++
                    y++
                }
                v[offset + k] = x
                if (x >= n && y >= m) {
                    found = d
                    break
                }
                k += 2
            }
            if (found >= 0) break
        }
        if (found < 0) return null
        // Walk back from the end through the saved frontiers.
        val script = ArrayList<Triple<Int, Int, Int>>()
        var x = n
        var y = m
        for (d in found downTo 1) {
            val frontier = trace[d]
            val at = d + 1
            val k = x - y
            val previousK = if (k == -d || (k != d && frontier[at + k - 1] < frontier[at + k + 1])) k + 1 else k - 1
            val previousX = frontier[at + previousK]
            val previousY = previousX - previousK
            while (x > previousX && y > previousY) {
                x--
                y--
                script += Triple(SAME, x, y)
            }
            if (x == previousX) {
                y--
                script += Triple(ADDED, x, y)
            } else {
                x--
                script += Triple(REMOVED, x, y)
            }
        }
        while (x > 0 && y > 0) {
            x--
            y--
            script += Triple(SAME, x, y)
        }
        script.reverse()
        return script
    }

    /** [lines] with every run of equal lines longer than twice [context] folded to the [context] lines at each end. */
    fun folded(lines: List<DiffLine>, context: Int = CONTEXT): List<DiffLine> {
        val out = ArrayList<DiffLine>()
        var index = 0
        while (index < lines.size) {
            if (lines[index] !is DiffLine.Same) {
                out += lines[index++]
                continue
            }
            var end = index
            while (end < lines.size && lines[end] is DiffLine.Same) end++
            val head = if (index == 0) 0 else context
            val tail = if (end == lines.size) 0 else context
            val run = end - index
            if (run > head + tail + 1) {
                for (i in index until index + head) out += lines[i]
                out += DiffLine.Skipped(run - head - tail)
                for (i in end - tail until end) out += lines[i]
            } else {
                for (i in index until end) out += lines[i]
            }
            index = end
        }
        return out
    }

    /** [lines] paired for two columns: a removed line beside the added line at the same place in its block of changes. */
    fun sideBySide(lines: List<DiffLine>): List<SideBySide> {
        val out = ArrayList<SideBySide>()
        var index = 0
        while (index < lines.size) {
            when (val line = lines[index]) {
                is DiffLine.Same, is DiffLine.Skipped -> {
                    out += SideBySide(line, line)
                    index++
                }
                else -> {
                    val removed = ArrayList<DiffLine>()
                    val added = ArrayList<DiffLine>()
                    while (index < lines.size && (lines[index] is DiffLine.Removed || lines[index] is DiffLine.Added)) {
                        if (lines[index] is DiffLine.Removed) removed += lines[index] else added += lines[index]
                        index++
                    }
                    for (row in 0 until maxOf(removed.size, added.size)) out += SideBySide(removed.getOrNull(row), added.getOrNull(row))
                }
            }
        }
        return out
    }
}
