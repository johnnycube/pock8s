package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.LabelSelector
import kotlinx.coroutines.flow.StateFlow

/**
 * What features and ViewModels use to move. Implemented once in the app shell on top of the navigation library, so
 * features never depend on that library or on each other.
 */
interface Navigator {
    val stack: StateFlow<DrillStack>

    /**
     * Goes to a top-level destination (dock, rail, palette, context switch): the stack is replaced with [route] as its
     * root, because a new destination is a new place, not one level deeper. Already there, it does nothing.
     */
    fun navigate(route: Route)

    /** One level deeper from the current screen: pushes [route]. */
    fun drill(route: Route)

    /**
     * Swaps the top route without growing the stack ([DrillStack.replaceTop]): another text beside the same list. The
     * default is back and drill, for a navigator that keeps no stack of its own.
     */
    fun replaceTop(route: Route) {
        back()
        drill(route)
    }

    /**
     * Back: pops one level, or drops the filter of a list a tapped label filtered ([DrillStack.back]). False when there
     * is nothing to do, so the shell decides what Back means on the root.
     */
    fun back(): Boolean

    /**
     * Filters [list] by [selector], or drops its filter when [selector] is null, where the list is on the stack
     * ([DrillStack.withLabelFilter]): a selector typed in its filter field or the palette, and its chip, also beside a
     * detail, which stays.
     */
    fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?)

    /** Replaces the whole stack, for example after unlock or when the shown cluster was removed. */
    fun reset(root: Route)
}
