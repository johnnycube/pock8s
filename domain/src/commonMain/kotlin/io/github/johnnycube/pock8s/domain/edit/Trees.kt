package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step

/** Reading and writing values of a [FieldNode] tree by [ObjectPath]. Pure; never throws on a shape it does not expect. */
internal object Trees {
    /** The value at [path] in [root], or null when it is absent. */
    fun at(root: FieldNode, path: ObjectPath): FieldNode? {
        var node: FieldNode = root
        for (step in path.steps) node = child(node, step) ?: return null
        return node
    }

    fun child(node: FieldNode, step: Step): FieldNode? = when (step) {
        is Step.Key -> (node as? FieldNode.Fields)?.get(step.name)
        is Step.Index -> (node as? FieldNode.Items)?.values?.getOrNull(step.index)
        is Step.Item -> (node as? FieldNode.Items)?.values?.firstOrNull { matches(it, step) }
    }

    /**
     * [root] with the value at [path] set to [value], or removed when [value] is null. A value that was not there is put
     * after the first of [before] (the steps that precede it where it comes from, nearest first) that the container
     * holds, else first. Null when the path's container is not there: nothing is guessed.
     */
    fun set(root: FieldNode, path: ObjectPath, value: FieldNode?, before: List<Step> = emptyList()): FieldNode? {
        if (path.isRoot) return value
        return setIn(root, path.steps, value, before)
    }

    private fun setIn(node: FieldNode, steps: List<Step>, value: FieldNode?, before: List<Step>): FieldNode? {
        val step = steps.first()
        if (steps.size > 1) {
            val inner = child(node, step) ?: return null
            val changed = setIn(inner, steps.drop(1), value, before) ?: return null
            return replaceChild(node, step, changed)
        }
        return when (node) {
            is FieldNode.Fields -> {
                val name = (step as? Step.Key)?.name ?: return null
                val at = node.entries.indexOfFirst { it.name == name }
                when {
                    value == null -> FieldNode.Fields(node.entries.filterIndexed { index, _ -> index != at })
                    at >= 0 -> FieldNode.Fields(node.entries.mapIndexed { index, field -> if (index == at) Field(name, value) else field })
                    else -> FieldNode.Fields(insert(node.entries, Field(name, value), position(node, before)))
                }
            }
            is FieldNode.Items -> {
                val at = when (step) {
                    is Step.Index -> step.index.takeIf { it in node.values.indices }
                    is Step.Item -> node.values.indexOfFirst { matches(it, step) }.takeIf { it >= 0 }
                    is Step.Key -> return null
                }
                when {
                    value == null -> if (at == null) node else FieldNode.Items(node.values.filterIndexed { index, _ -> index != at })
                    at != null -> FieldNode.Items(node.values.mapIndexed { index, item -> if (index == at) value else item })
                    step is Step.Index && step.index == node.values.size -> FieldNode.Items(node.values + value)
                    step is Step.Index -> null
                    else -> FieldNode.Items(insert(node.values, value, position(node, before)))
                }
            }
            else -> null
        }
    }

    private fun replaceChild(node: FieldNode, step: Step, value: FieldNode): FieldNode? = when {
        node is FieldNode.Fields && step is Step.Key ->
            FieldNode.Fields(node.entries.map { if (it.name == step.name) Field(it.name, value) else it })
        node is FieldNode.Items && step is Step.Index -> FieldNode.Items(
            node.values.mapIndexed { index, item ->
                if (index ==
                    step.index
                ) {
                    value
                } else {
                    item
                }
            },
        )
        node is FieldNode.Items && step is Step.Item -> {
            val at = node.values.indexOfFirst { matches(it, step) }
            FieldNode.Items(node.values.mapIndexed { index, item -> if (index == at) value else item })
        }
        else -> null
    }

    /** Where a new value goes: right after the nearest of [before] that [container] holds, else first. */
    private fun position(container: FieldNode, before: List<Step>): Int {
        for (step in before) {
            val at = when {
                container is FieldNode.Fields && step is Step.Key -> container.entries.indexOfFirst { it.name == step.name }
                container is FieldNode.Items && step is Step.Item -> container.values.indexOfFirst { matches(it, step) }
                else -> -1
            }
            if (at >= 0) return at + 1
        }
        return 0
    }

    private fun <T> insert(list: List<T>, value: T, at: Int): List<T> = list.toMutableList().apply { add(at.coerceIn(0, size), value) }

    /** The steps that lead to the values of [container], in its order: keys of an object, keyed items of a keyed list. */
    fun steps(container: FieldNode, keys: List<String>?): List<Step>? = when (container) {
        is FieldNode.Fields -> container.entries.map { Step.Key(it.name) }
        is FieldNode.Items -> keys?.let { names -> keyedSteps(container, names) }
        else -> null
    }

    /**
     * The item step of every item of [list] by [keys], or null when the list cannot be read by them: an item that is no
     * object, a key field that is missing or not a scalar, or two items with the same key.
     */
    fun keyedSteps(list: FieldNode.Items, keys: List<String>): List<Step.Item>? {
        val steps = list.values.map { item ->
            val fields = item as? FieldNode.Fields ?: return null
            Step.Item(keys.map { key -> Field(key, fields[key]?.takeIf(::isScalar) ?: return null) })
        }
        return steps.takeIf { it.distinct().size == it.size }
    }

    private fun matches(item: FieldNode, step: Step.Item): Boolean {
        val fields = item as? FieldNode.Fields ?: return false
        return step.keys.all { key -> fields[key.name] == key.value }
    }

    private fun isScalar(node: FieldNode): Boolean =
        node is FieldNode.Text || node is FieldNode.Numeric || node is FieldNode.Bool || node == FieldNode.Null

    /**
     * Whether [a] and [b] say the same: objects regardless of the order of their keys, lists in order, numbers by their
     * literal, and two masked values only when both carry the same fingerprint. Two masked values without one cannot be
     * told apart, so they count as different: a diff shows a change it cannot rule out rather than hide one.
     */
    fun same(a: FieldNode?, b: FieldNode?): Boolean = when {
        a == null || b == null -> a == null && b == null
        a is FieldNode.Masked && b is FieldNode.Masked -> a.fingerprint != null && a.fingerprint == b.fingerprint
        a is FieldNode.Fields && b is FieldNode.Fields ->
            a.entries.size == b.entries.size && a.entries.all { field -> same(field.value, b[field.name]) }
        a is FieldNode.Items && b is FieldNode.Items ->
            a.values.size == b.values.size &&
                a.values.indices.all { same(a.values[it], b.values[it]) }
        else -> a == b
    }

    /** Every masked value of [root] with its path; positions in lists without keys are indices. */
    fun masked(root: FieldNode, path: ObjectPath = ObjectPath.ROOT): List<Pair<ObjectPath, FieldNode.Masked>> = when (root) {
        is FieldNode.Masked -> listOf(path to root)
        is FieldNode.Fields -> root.entries.flatMap { masked(it.value, path + Step.Key(it.name)) }
        is FieldNode.Items -> root.values.flatMapIndexed { index, item -> masked(item, path + Step.Index(index)) }
        else -> emptyList()
    }
}
