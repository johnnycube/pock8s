package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldStep

/**
 * Flattens object content into tree lines, so spec and status of any kind, unknown CRDs included, render as one
 * foldable list without knowing the schema. Lines are built off the main thread with the rest of the state.
 */
internal object FieldTree {
    fun lines(node: FieldNode?): List<TreeLine> {
        val out = ArrayList<TreeLine>()
        when (node) {
            is FieldNode.Fields -> node.entries.forEach { add(out, it.name, it.value, "", 0) }
            is FieldNode.Items -> node.values.forEachIndexed { index, value -> add(out, "[$index]", value, "", 0) }
            null -> Unit
            else -> add(out, "", node, "", 0)
        }
        return out
    }

    private fun add(out: MutableList<TreeLine>, key: String, node: FieldNode, parent: String, depth: Int) {
        val id = if (parent.isEmpty()) key else "$parent.$key"
        when (node) {
            is FieldNode.Fields -> {
                out += TreeLine(id, depth, key, TreeValue.Branch(node.entries.size, list = false))
                node.entries.forEach { add(out, it.name, it.value, id, depth + 1) }
            }
            is FieldNode.Items -> {
                out += TreeLine(id, depth, key, TreeValue.Branch(node.values.size, list = true))
                node.values.forEachIndexed { index, value -> add(out, "[$index]", value, id, depth + 1) }
            }
            is FieldNode.Text -> out += TreeLine(id, depth, key, TreeValue.Scalar(node.value, ScalarKind.TEXT))
            is FieldNode.Numeric -> out += TreeLine(id, depth, key, TreeValue.Scalar(node.literal, ScalarKind.NUMBER))
            is FieldNode.Bool -> out += TreeLine(id, depth, key, TreeValue.Scalar(node.value.toString(), ScalarKind.BOOLEAN))
            FieldNode.Null -> out += TreeLine(id, depth, key, TreeValue.Scalar("null", ScalarKind.NULL))
            is FieldNode.Masked -> out += TreeLine(id, depth, key, TreeValue.Hidden(node.length))
        }
    }

    /** Lines left when the branches in [collapsed] are closed. */
    fun visible(lines: List<TreeLine>, collapsed: Set<String>): List<TreeLine> {
        if (collapsed.isEmpty()) return lines
        val out = ArrayList<TreeLine>(lines.size)
        var hiddenBelow = -1
        for (line in lines) {
            if (hiddenBelow >= 0) {
                if (line.depth > hiddenBelow) continue
                hiddenBelow = -1
            }
            out += line
            if (line.value is TreeValue.Branch && line.id in collapsed) hiddenBelow = line.depth
        }
        return out
    }

    /**
     * Where [line] sits below the node its [lines] were built from, for the schema: keys as they are, any item of a
     * list as one step. Read off the lines above it when a description is asked for, so no line carries a path it
     * will almost never need. Empty when [line] is not one of [lines].
     */
    fun path(lines: List<TreeLine>, line: TreeLine): FieldPath {
        var index = lines.indexOfFirst { it === line }
        if (index < 0) return FieldPath()
        val steps = ArrayDeque<FieldStep>()
        var current = line
        while (true) {
            // The parent is the nearest line above that is one level less deep.
            var parent: TreeLine? = null
            while (current.depth > 0 && parent == null && --index >= 0) {
                parent = lines[index].takeIf { it.depth == current.depth - 1 }
            }
            val inList = (parent?.value as? TreeValue.Branch)?.list == true
            steps.addFirst(if (inList) FieldStep.Item else FieldStep.Key(current.key))
            current = parent ?: break
        }
        return FieldPath(steps)
    }
}
