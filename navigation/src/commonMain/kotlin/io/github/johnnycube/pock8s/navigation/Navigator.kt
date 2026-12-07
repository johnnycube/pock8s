package io.github.johnnycube.pock8s.navigation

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
     * Back: pops one level, or drops the filter of a list a tapped label filtered ([DrillStack.back]). False when there
     * is nothing to do, so the shell decides what Back means on the root.
     */
    fun back(): Boolean

    /**
     * Drops the tapped label of [list] where the list is on the stack ([DrillStack.withoutLabelFilter]), and keeps what
     * is above it: the chip of a list beside a detail.
     */
    fun dropLabelFilter(list: Route.ResourceList)

    /** Replaces the whole stack, for example after unlock or when the shown cluster was removed. */
    fun reset(root: Route)
}
