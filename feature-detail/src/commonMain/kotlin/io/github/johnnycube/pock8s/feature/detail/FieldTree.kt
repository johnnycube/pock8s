package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.FieldNode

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
}
