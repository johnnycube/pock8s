package io.github.johnnycube.pock8s.ui.list

/**
 * One key per row of a lazy list whose rows are [names] of the cluster. Kubernetes gives each condition type, container name,
 * object and uid once, but not every API server keeps to it, and two rows with one key crash the list. A repeated name carries
 * how often it came before, so a row keeps its key when others come or go.
 */
fun lazyKeys(section: String, names: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return names.map { name ->
        val before = seen[name] ?: 0
        seen[name] = before + 1
        "$section:$before:$name"
    }
}
