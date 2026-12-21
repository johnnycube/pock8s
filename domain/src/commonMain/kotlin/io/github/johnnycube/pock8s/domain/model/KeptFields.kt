package io.github.johnnycube.pock8s.domain.model

/**
 * The part of an object a descriptor reads (0.5 design, section 3): `apiVersion`, `kind` and the subtrees at the leading
 * keys of its paths. A list row holds only this much of its object, and the descriptor engine converts only this much, so
 * a large spec it never reads costs nothing.
 */
object KeptFields {
    /** A row whose kept part has more nodes than this is not read by the descriptor (0.5 design, section 3, step 4). */
    const val MAX_NODES: Int = 512

    private val ALWAYS = listOf("apiVersion", "kind")

    /**
     * What to keep of an object, as a tree of keys: a [whole] node keeps its subtree, any other keeps only its
     * [children]. The one reduction of a row's object: data-kube walks its JSON with it, [of] walks fields, so the two
     * cannot disagree (A2 review L2).
     */
    class Plan internal constructor() {
        private val childNodes = LinkedHashMap<String, Plan>()

        val children: Map<String, Plan> get() = childNodes

        var whole: Boolean = false
            private set

        internal fun child(name: String): Plan = childNodes.getOrPut(name) { Plan() }

        internal fun keepWhole() {
            whole = true
            childNodes.clear()
        }
    }

    /**
     * The plan for [paths]: `apiVersion`, `kind` and the subtrees at each path's leading key steps. A path that meets an
     * index or an item step keeps the subtree where it stands; a path that does not start with a key keeps nothing more,
     * as a row never holds its whole object. A wider path wins whatever the order.
     */
    fun plan(paths: Set<ObjectPath>): Plan {
        val root = Plan()
        for (key in ALWAYS) root.child(key).keepWhole()
        for (path in paths) {
            val keys = path.steps.takeWhile { it is ObjectPath.Step.Key }.map { (it as ObjectPath.Step.Key).name }
            if (keys.isEmpty()) continue
            var node = root
            for (key in keys) {
                if (node.whole) break
                node = node.child(key)
            }
            if (!node.whole) node.keepWhole()
        }
        return root
    }

    /**
     * [content] reduced by the [plan] of [paths]. A path that runs through a value that is not an object keeps nothing
     * below the last object it reached; fields keep their order.
     */
    fun of(content: FieldNode.Fields, paths: Set<ObjectPath>): FieldNode.Fields = keep(content, plan(paths))

    private fun keep(fields: FieldNode.Fields, plan: Plan): FieldNode.Fields = FieldNode.Fields(
        fields.entries.mapNotNull { field ->
            val child = plan.children[field.name] ?: return@mapNotNull null
            when {
                child.whole -> field
                field.value is FieldNode.Fields -> Field(field.name, keep(field.value, child))
                else -> null
            }
        },
    )

    /** The number of nodes in [node], counted up to [limit] + 1 at most, so a huge tree costs no more than the limit. */
    fun nodes(node: FieldNode, limit: Int = MAX_NODES): Int {
        var count = 0
        val stack = ArrayDeque<FieldNode>()
        stack.addLast(node)
        while (stack.isNotEmpty() && count <= limit) {
            val next = stack.removeLast()
            count++
            when (next) {
                is FieldNode.Fields -> next.entries.forEach { stack.addLast(it.value) }
                is FieldNode.Items -> next.values.forEach { stack.addLast(it) }
                else -> Unit
            }
        }
        return count
    }
}
