package io.github.johnnycube.pock8s.feature.shell

import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.layout.LayoutClass

/** What the content area shows: one route, or a list with the detail of its selected row beside it. */
data class Panes(val primary: Route, val secondary: Route? = null)

internal object PaneLayout {
    /**
     * Medium and expanded windows put a detail next to the list it was opened from (spec, "Tablet requirements": the
     * detail pane follows the selected row). The stack stays the same at every size, so rotating back to compact simply
     * shows the detail on its own and Back still returns to the list.
     */
    fun panesFor(stack: DrillStack, layoutClass: LayoutClass): Panes {
        val top = stack.top
        val below = stack.routes.getOrNull(stack.routes.lastIndex - 1)
        return if (layoutClass.showsListAndDetail && top is Route.Detail && below is Route.ResourceList) {
            Panes(primary = below, secondary = top)
        } else if (layoutClass == LayoutClass.EXPANDED && top is Route.LicenceText && below == Route.Licences) {
            // The licence texts sit beside their list on a tablet in landscape; Back, Esc and the arrow follow the stack.
            Panes(primary = below, secondary = top)
        } else {
            Panes(primary = top)
        }
    }
}
