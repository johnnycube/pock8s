package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.LabelSelector
import kotlinx.serialization.Serializable

/**
 * The back stack of one top-level destination, k9s style: Enter drills one level deeper (Deployment, its Pods, one
 * Pod), Back pops one level, and the root is never popped, so Back on the root leaves the decision to the shell (close
 * the app or go Home) instead of showing an empty screen.
 *
 * Immutable, so a `StateFlow` of it is enough for the UI and a saved copy can never change under the shell's feet.
 * Serializable so the stack survives process death.
 */
@Serializable
data class DrillStack(
    val root: Route,
    /** Routes above [root], oldest first. */
    val above: List<Route> = emptyList(),
) {
    val top: Route get() = above.lastOrNull() ?: root

    val size: Int get() = above.size + 1

    val canPop: Boolean get() = above.isNotEmpty()

    /** Bottom to top, for breadcrumbs. */
    val routes: List<Route> get() = listOf(root) + above

    /**
     * The routes whose state stays: those on the stack, and for each list a tapped label filtered, the same list without
     * the filter, which [back] brings back where it was even when the filter replaced it in place. Every other route left
     * for good, and the screen state and the ViewModels kept for it go: a route opened again starts afresh (a discarded
     * edit draft must not come back, M4-1 A5).
     */
    val kept: Set<Route>
        get() = routes.toSet() +
            routes.filterIsInstance<Route.ResourceList>().filter { it.labelFilter != null }.map { it.copy(labelFilter = null) }

    fun push(route: Route): DrillStack = copy(above = above + route)

    /** Whether Back has something to do here; false leaves Back to the shell (close the app or go Home). */
    val canGoBack: Boolean get() = canPop || filteredByLabel != null

    /**
     * What Back does. On a list that a tapped label filtered it drops the filter and stays on the list: Back undoes the
     * filter, not the step that led to it. Everywhere else it [pop]s.
     */
    fun back(): DrillStack = filteredByLabel?.let(::withoutLabelFilter) ?: pop()

    /**
     * The stack with the topmost [list] shown without its tapped label, and everything above it kept. When the route
     * right below is that same list unfiltered (the filter was pushed onto it, as a label tapped in the list's own
     * pane is), the filtered list goes, so the same list never sits twice on the stack; otherwise the unfiltered list
     * takes its place at its depth. A stack without [list] is returned unchanged.
     */
    fun withoutLabelFilter(list: Route.ResourceList): DrillStack {
        val index = routes.lastIndexOf(list)
        if (list.labelFilter == null || index < 0) return this
        val unfiltered = list.copy(labelFilter = null)
        val kept = if (index > 0 && routes[index - 1] == unfiltered) {
            routes.filterIndexed { i, _ -> i != index }
        } else {
            routes.mapIndexed { i, route -> if (i == index) unfiltered else route }
        }
        return DrillStack(kept.first(), kept.drop(1))
    }

    /**
     * The stack with the topmost [list] filtered by [selector] (a selector typed in the palette or the filter field
     * means what a tapped label means), or without its filter when [selector] is null ([withoutLabelFilter]). An
     * unfiltered list on top gets the filtered one pushed onto it, as a label tapped in its own pane does, so the first
     * Back returns to it where it was. A list that has a filter, or that is not on top (beside a detail), is filtered in
     * place: one list has one label filter, and one Back still clears it. A stack without [list] is returned unchanged.
     */
    fun withLabelFilter(list: Route.ResourceList, selector: LabelSelector?): DrillStack {
        if (selector == null) return withoutLabelFilter(list)
        val index = routes.lastIndexOf(list)
        if (index < 0 || list.labelFilter == selector) return this
        val filtered = list.copy(labelFilter = selector)
        if (list.labelFilter == null && index == routes.lastIndex) return push(filtered)
        val kept = routes.mapIndexed { i, route -> if (i == index) filtered else route }
        return DrillStack(kept.first(), kept.drop(1))
    }

    private val filteredByLabel: Route.ResourceList? get() = (top as? Route.ResourceList)?.takeIf { it.labelFilter != null }

    /** Drops the top route. On the root it returns this stack unchanged. */
    fun pop(): DrillStack = if (canPop) copy(above = above.dropLast(1)) else this

    /** Swaps the top route, for example another detail tab, without growing the stack. On the root it replaces the root. */
    fun replaceTop(route: Route): DrillStack = if (canPop) copy(above = above.dropLast(1) + route) else DrillStack(route)

    fun resetTo(root: Route): DrillStack = DrillStack(root)
}
