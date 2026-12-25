package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.layout.LocalPaneWish
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How the shell divides its width between a list and the detail that was opened above it. */
@OptIn(ExperimentalTestApi::class)
class ShellPaneSplitTest {
    private val list = Route.ResourceList(ClusterId("lab"), GroupKind.POD, NamespaceScope.Named("shop"))
    private val detail = Route.Detail(ClusterId("lab"), ObjectRef(GroupKind.POD, "shop", "api-1"))
    private var need by mutableStateOf<Dp?>(null)

    /** The widths the list was laid out with, one after the other. */
    private val widths = mutableListOf<Int>()

    /** A window that leaves [room] for the panes beside the rail. */
    private fun shell(
        room: Int,
        rail: Int = RAIL,
        direction: LayoutDirection = LayoutDirection.Ltr,
        block: DesktopComposeUiTest.() -> Unit,
    ) {
        widths.clear()
        val state = ShellSamples.home.copy(stack = DrillStack(Route.Home, listOf(list, detail)))
        ScreenshotMatrix.renderWindow(room + rail, 900, content = {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                ShellScreen(state, onIntent = {}, routeContent = { route ->
                    if (route == list) {
                        val wish = LocalPaneWish.current
                        val wanted = need
                        SideEffect { wish?.listLeast = wanted }
                        Box(Modifier.fillMaxSize().onSizeChanged { widths += it.width })
                    } else {
                        assertEquals(null, LocalPaneWish.current)
                    }
                })
            }
        }, block = block)
    }

    private fun DesktopComposeUiTest.width(pane: String) = onNodeWithTag(pane).fetchSemanticsNode().size.width

    @Test
    fun theListsWishWidensThePrimaryPane() {
        need = 775.4.dp
        shell(1192) {
            assertEquals(776, width(ShellTags.PRIMARY_PANE))
            assertEquals(415, width(ShellTags.SECONDARY_PANE))
        }
    }

    @Test
    fun aWishTooWideKeepsTheShare() {
        need = 775.4.dp
        shell(1136) { assertEquals(454, width(ShellTags.PRIMARY_PANE)) }
        shell(1137) { assertEquals(776, width(ShellTags.PRIMARY_PANE)) }
    }

    @Test
    fun noWishIsTheShare() = shell(1192) {
        assertEquals(476, width(ShellTags.PRIMARY_PANE))
        assertEquals(715, width(ShellTags.SECONDARY_PANE))
    }

    @Test
    fun mediumIgnoresTheWish() {
        need = 420.dp
        shell(800, rail = 0) { assertEquals(360, width(ShellTags.PRIMARY_PANE)) }
    }

    /** The rail is on the right then, and the list beside it as in the left-to-right order. */
    @Test
    fun rightToLeftTheListStandsRightOfTheDetail() = listOf(1192 to RAIL, 800 to 0).forEach { (room, rail) ->
        shell(room, rail, LayoutDirection.Rtl) {
            val list = onNodeWithTag(ShellTags.PRIMARY_PANE).fetchSemanticsNode().boundsInRoot
            val detail = onNodeWithTag(ShellTags.SECONDARY_PANE).fetchSemanticsNode().boundsInRoot
            assertTrue(detail.right <= list.left, "$room: the detail at $detail, the list at $list")
        }
    }

    @Test
    fun theFirstFrameAlreadyHasTheFinalWidths() {
        need = 775.4.dp
        shell(1192) { assertEquals(listOf(776), widths) }
    }

    /** Usage columns appear: the list is never laid out with its old width and its new columns. */
    @Test
    fun aNeedThatChangesMovesThePanesInTheSameFrame() = shell(1192) {
        mainClock.autoAdvance = false
        need = 775.4.dp
        mainClock.advanceTimeByFrame()
        assertEquals(776, width(ShellTags.PRIMARY_PANE))
        assertEquals(listOf(476, 776), widths)
    }

    private companion object {
        const val RAIL = 88
    }
}
