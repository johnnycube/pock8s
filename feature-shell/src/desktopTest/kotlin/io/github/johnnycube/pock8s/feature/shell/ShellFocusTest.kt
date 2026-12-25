package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where a screen reader and a keyboard are after the screen changed: at the top of the new one. */
@OptIn(ExperimentalTestApi::class)
class ShellFocusTest {
    private val lab = ClusterId("lab")
    private val pods = Route.ResourceList(lab, GroupKind.POD, NamespaceScope.Named("shop"))
    private val detail = Route.Detail(lab, ObjectRef(GroupKind.POD, "shop", "api-1"))
    private var stack by mutableStateOf(DrillStack(Route.Home))

    /** Two buttons a screen, tagged with its route. */
    private fun shell(size: ScreenshotSize, first: DrillStack, block: DesktopComposeUiTest.() -> Unit) {
        stack = first
        ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = {
            ShellScreen(ShellSamples.home.copy(stack = stack), onIntent = {}, routeContent = { route ->
                Column {
                    repeat(2) { TextButton({}, Modifier.testTag(button(route, it))) { Text("Button $it") } }
                }
            })
        }) { block() }
    }

    private fun button(route: Route, index: Int) = "${route::class.simpleName}-$index"

    private fun ComposeUiTest.title(pane: String): String? =
        onNodeWithTag(pane).fetchSemanticsNode().config.getOrNull(SemanticsProperties.PaneTitle)

    private fun ComposeUiTest.tab(back: Boolean = false) {
        onRoot().performKeyInput { if (back) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab) }
        waitForIdle()
    }

    @Test
    fun `every screen has a title that is announced when it opens`() = shell(ScreenshotSize.COMPACT, DrillStack(Route.Home)) {
        assertEquals("Clusters", title(ShellTags.PRIMARY_PANE))
        val titles = mapOf(
            pods to "pod in shop",
            detail to "pod/api-1",
            Route.Detail(lab, ObjectRef(GroupKind.POD, "shop", "api\u202E")) to "pod/api‹U+202E›",
            Route.Edit(lab, detail.ref) to "Edit pod/api-1",
            Route.PortForward(lab, detail.ref) to "Port-forward to pod/api-1",
            Route.Terminal(lab, detail.ref, "web") to "Shell in api-1/web",
            Route.Settings to "Settings",
            Route.ClusterSettings(lab) to "Cluster settings",
            Route.Licences to "Licences",
        )
        for ((route, title) in titles) {
            stack = DrillStack(Route.Home, listOf(route))
            waitForIdle()
            assertEquals(title, title(ShellTags.PRIMARY_PANE))
        }
    }

    /** As the list's own title: also before the server's kinds are known, when the bar still has the chosen namespace. */
    @Test
    fun `a list of a kind without namespaces names none in its title`() {
        val nodes = Route.ResourceList(lab, GroupKind.NODE, NamespaceScope.Named("shop"))
        shell(ScreenshotSize.COMPACT, DrillStack(Route.Home, listOf(nodes))) {
            assertEquals("node", title(ShellTags.PRIMARY_PANE))
        }
    }

    @Test
    fun `a list and the detail beside it each have their own title`() =
        shell(ScreenshotSize.MEDIUM, DrillStack(Route.Home, listOf(pods, detail))) {
            assertEquals("pod in shop", title(ShellTags.PRIMARY_PANE))
            assertEquals("pod/api-1", title(ShellTags.SECONDARY_PANE))
        }

    @Test
    fun `the first Tab on a new screen reaches its first control`() = shell(ScreenshotSize.COMPACT, DrillStack(Route.Home, listOf(pods))) {
        onNodeWithTag(button(pods, 1)).requestFocus()
        stack = DrillStack(Route.Home, listOf(pods, detail))
        waitForIdle()
        tab()
        onNodeWithTag(button(detail, 0)).assertIsFocused()
        stack = DrillStack(Route.Home, listOf(pods))
        waitForIdle()
        tab()
        onNodeWithTag(button(pods, 0)).assertIsFocused()
    }

    /** The pane and the shell's root draw no ring, so a stop there would show nothing. Neither is a control. */
    @Test
    fun `Tab and Shift+Tab stop only on what draws a ring`() = ScreenshotSize.entries.forEach { size ->
        shell(size, DrillStack(Route.Home, listOf(pods))) {
            stack = DrillStack(Route.Home, listOf(pods, detail))
            waitForIdle()
            tab()
            for (back in listOf(true, false)) {
                val stops = List(STOPS) {
                    tab(back)
                    onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.TestTag) ?: "a control" }
                }
                // The pane has no semantics of its own focus: with it, no node is focused.
                assertTrue(stops.all { it.size == 1 }, "$size, back $back: $stops")
                assertTrue(stops.none { ShellTags.ROOT in it }, "$size, back $back: $stops")
            }
        }
    }

    @Test
    fun `a list that stays beside its detail keeps the focus on its row`() =
        shell(ScreenshotSize.MEDIUM, DrillStack(Route.Home, listOf(pods))) {
            onNodeWithTag(button(pods, 1)).requestFocus()
            stack = DrillStack(Route.Home, listOf(pods, detail))
            waitForIdle()
            onNodeWithTag(button(pods, 1)).assertIsFocused()
        }

    @Test
    fun `a picker gives the focus back to its chip`() = ScreenshotSize.entries.forEach { size ->
        val harness = ShellHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = { LiveShell(viewModel) }) {
                onNodeWithTag(ContextTags.KIND).requestFocus()
                onRoot().performKeyInput { pressKey(Key.Enter) }
                waitForIdle()
                assertEquals(true, viewModel.state.value.hasOverlay, "$size")
                onRoot().performKeyInput { pressKey(Key.Escape) }
                waitForIdle()
                assertEquals(false, viewModel.state.value.hasOverlay, "$size")
                onNodeWithTag(ContextTags.KIND).assertIsFocused()
            }
        } finally {
            scope.cancel()
        }
    }

    private companion object {
        /** More than the shell has controls, so the walk goes round. */
        const val STOPS = 30
    }
}
