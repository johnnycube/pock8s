package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onFirst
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
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.LocalScreenReader
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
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
    private var bar by mutableStateOf(ShellSamples.home.bar)
    private var picker by mutableStateOf(false)
    private var palette by mutableStateOf(false)

    /** Whether screens show a title of their own. */
    private var ownTitle = false

    /** The control a screen reader is on, by its tag; null without one. */
    private var place: ReaderPlace? = null
    private var readerOn by mutableStateOf<String?>(null)

    /** Two buttons a screen, tagged with its route. With a [reader] on a phone's screen that is only touched. */
    private fun shell(
        size: ScreenshotSize,
        first: DrillStack,
        touch: Boolean = false,
        reader: Boolean = false,
        block: DesktopComposeUiTest.() -> Unit,
    ) {
        stack = first
        picker = false
        palette = false
        bar = ShellSamples.home.bar
        readerOn = null
        val reads = ReaderPlace()
        reads.mark = { readerOn }
        ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = {
            val modes = LocalInputModeManager.current
            remember { if (touch) modes.requestInputMode(InputMode.Touch) }
            CompositionLocalProvider(LocalScreenReader provides reader, LocalReaderPlace provides reads) {
                Shell()
            }
        }) {
            place = reads
            reads.bring = { mark ->
                val to = if (mark is String) mark.takeIf { there(it) } else marked(mark)
                (to != null).also { if (it) readerIsOn(to) }
            }
            block()
        }
    }

    @Composable
    private fun Shell() = ShellScreen(
        ShellSamples.home.copy(
            stack = stack,
            bar = bar,
            picker = ShellSamples.kindPicker.picker.takeIf { picker },
            palette = PaletteRequest(1).takeIf { palette },
        ),
        onIntent = {
            if (it is ShellIntent.OpenPalette) palette = true
            if (it is ShellIntent.ClosePicker) picker = false
        },
        palette = {
            Overlay("Commands", OverlayPlacement.DIALOG, onDismiss = { palette = false }) {
                val field = remember { FocusRequester() }
                LaunchedEffect(Unit) { field.requestFocus() }
                TextField("", {}, Modifier.focusRequester(field).testTag("field"))
            }
        },
        routeContent = { route ->
            Column {
                if (ownTitle) Text("Own title", Modifier.screenTitle())
                repeat(2) {
                    val tag = button(route, it)
                    TextButton({}, Modifier.focusReturnsHere(tag).testTag(tag)) { Text("Button $it") }
                }
            }
        },
    )

    private fun ComposeUiTest.readerIsOn(tag: String?) {
        readerOn = tag
        place?.at(tag)
    }

    /** What the title that carries the [mark] says. */
    private fun ComposeUiTest.marked(mark: Any): String? {
        val carries = SemanticsMatcher("carries the mark") { node -> node.config.any { it.value === mark } }
        return onAllNodes(carries).fetchSemanticsNodes().singleOrNull()?.config
            ?.let {
                it.getOrNull(SemanticsProperties.ContentDescription)?.single() ?: it.getOrNull(SemanticsProperties.Text)?.single()?.text
            }
    }

    private fun ComposeUiTest.there(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** The button of the palette; a wide window has it twice. */
    private fun ComposeUiTest.command() = onAllNodes(hasTestTag(ContextTags.COMMAND)).onFirst()

    /** Longer than the wait until a screen reader knows the new controls. */
    private fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    private fun button(route: Route, index: Int) = "${route::class.simpleName}-$index"

    private fun titleOf(pane: String) = isHeading() and hasAnyAncestor(hasTestTag(pane))

    /** The one title of a pane. A pane title would say it twice. */
    private fun ComposeUiTest.title(pane: String): String? {
        assertEquals(null, onNodeWithTag(pane).fetchSemanticsNode().config.getOrNull(SemanticsProperties.PaneTitle))
        return onNode(titleOf(pane)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.single()
    }

    private fun ComposeUiTest.tab(back: Boolean = false) {
        onRoot().performKeyInput { if (back) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab) }
        waitForIdle()
    }

    @Test
    fun `every screen has one title, a heading, and no pane title`() = shell(ScreenshotSize.COMPACT, DrillStack(Route.Home)) {
        assertEquals("Clusters", title(ShellTags.PRIMARY_PANE))
        val titles = mapOf(
            pods to "pods in shop",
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
            assertEquals("nodes", title(ShellTags.PRIMARY_PANE))
        }
    }

    /** The pods of a node, opened from the list of nodes: the bar still has the nodes, which are in no namespace. */
    @Test
    fun `a drilled list says all namespaces`() = shell(ScreenshotSize.COMPACT, DrillStack(Route.Home)) {
        bar = bar.copy(kind = ShellBadges.kind(Fixtures.nodes), namespace = NamespaceScope.ClusterWide)
        stack = DrillStack(Route.Home, listOf(pods.copy(scope = NamespaceScope.All)))
        waitForIdle()
        assertEquals("pods in all", title(ShellTags.PRIMARY_PANE))
    }

    /** A kind of the cluster's own that has no namespaces, while the bar has another kind or none yet. */
    @Test
    fun `a list of an unknown kind without namespaces names none either`() {
        val issuers = Route.ResourceList(lab, GroupKind("cert-manager.io", "ClusterIssuer"), NamespaceScope.ClusterWide)
        shell(ScreenshotSize.COMPACT, DrillStack(Route.Home, listOf(issuers))) {
            for (kind in listOf(ShellBadges.kind(Fixtures.nodes), null)) {
                bar = bar.copy(kind = kind)
                waitForIdle()
                assertEquals("clusterissuers", title(ShellTags.PRIMARY_PANE))
            }
        }
    }

    @Test
    fun `a screen's own title takes the place of the shell's`() {
        ownTitle = true
        shell(ScreenshotSize.COMPACT, DrillStack(Route.Home), reader = true, touch = true) {
            stack = DrillStack(Route.Home, listOf(pods))
            settle()
            onNode(titleOf(ShellTags.PRIMARY_PANE)).assert(hasText("Own title")).assertIsFocused()
        }
    }

    @Test
    fun `a list and the detail beside it each have their own title`() =
        shell(ScreenshotSize.MEDIUM, DrillStack(Route.Home, listOf(pods, detail))) {
            assertEquals("pods in shop", title(ShellTags.PRIMARY_PANE))
            assertEquals("pod/api-1", title(ShellTags.SECONDARY_PANE))
        }

    @Test
    fun `the first Tab on a new screen reaches its first control`() = shell(ScreenshotSize.COMPACT, DrillStack(Route.Home, listOf(pods))) {
        onNodeWithTag(button(pods, 1)).requestFocus()
        stack = DrillStack(Route.Home, listOf(pods, detail))
        waitForIdle()
        onNode(titleOf(ShellTags.PRIMARY_PANE)).assertIsFocused()
        tab()
        onNodeWithTag(button(detail, 0)).assertIsFocused()
        val other = Route.ResourceList(lab, GroupKind.NODE, NamespaceScope.ClusterWide)
        stack = DrillStack(Route.Home, listOf(other))
        waitForIdle()
        tab()
        onNodeWithTag(button(other, 0)).assertIsFocused()
    }

    @Test
    fun `with a screen reader the title has the focus in touch mode`() = ScreenshotSize.entries.forEach { size ->
        shell(size, DrillStack(Route.Home), touch = true, reader = true) {
            for (route in listOf(pods, Route.Settings, pods.copy(scope = NamespaceScope.All))) {
                stack = DrillStack(Route.Home, listOf(route))
                settle()
                onNode(titleOf(ShellTags.PRIMARY_PANE)).assertIsFocused()
            }
        }
    }

    /** TalkBack stays on the control that opened the screen, as an entry of the rail, when it is only given the focus. */
    @Test
    fun `a screen reader is brought to the title and not only the focus`() = ScreenshotSize.entries.forEach { size ->
        shell(size, DrillStack(Route.Home), touch = true, reader = true) {
            readerIsOn(ContextTags.COMMAND)
            stack = DrillStack(Route.Home, listOf(pods))
            settle()
            assertEquals("pods in shop", readerOn, "$size")
        }
    }

    /** The keyboard's focus stays on the row, so that the arrows go on through the list; a reader goes to what it opened. */
    @Test
    fun `a screen reader goes to the detail that opens beside its list and back to the row`() =
        listOf(ScreenshotSize.MEDIUM, ScreenshotSize.EXPANDED).forEach { size ->
            shell(size, DrillStack(Route.Home, listOf(pods)), touch = true, reader = true) {
                readerIsOn(button(pods, 1))
                stack = DrillStack(Route.Home, listOf(pods, detail))
                settle()
                assertEquals("pod/api-1", readerOn, "$size")
                readerIsOn(null)
                stack = DrillStack(Route.Home, listOf(pods))
                settle()
                onNodeWithTag(button(pods, 1)).assertIsFocused()
            }
        }

    /** No ring and nothing to read, but the shell's keys work. */
    @Test
    fun `by touch alone no title and no control has the focus`() = shell(ScreenshotSize.COMPACT, DrillStack(Route.Home), touch = true) {
        stack = DrillStack(Route.Home, listOf(pods))
        settle()
        onAllNodes(isFocused()).assertCountEquals(0)
        onRoot().performKeyInput { pressKey(Key.Slash) }
        waitForIdle()
        assertEquals(true, palette)
    }

    @Test
    fun `a screen that changed under a sheet gets its title when the sheet closes`() = shell(
        ScreenshotSize.COMPACT,
        DrillStack(Route.Home),
    ) {
        picker = true
        waitForIdle()
        stack = DrillStack(Route.Home, listOf(pods))
        settle()
        onNodeWithTag(PickerTags.SEARCH).assertExists()
        assertEquals(0, onAllNodes(titleOf(ShellTags.PRIMARY_PANE)).fetchSemanticsNodes().size)
        picker = false
        settle()
        onNode(titleOf(ShellTags.PRIMARY_PANE)).assertIsFocused()
    }

    /** TalkBack goes by these: the list, the detail beside it, then the dock or the rail, which have none. */
    @Test
    fun `the panes are read before the dock and the rail`() = shell(ScreenshotSize.EXPANDED, DrillStack(Route.Home, listOf(pods, detail))) {
        fun index(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config.run {
            assertEquals(true, getOrNull(SemanticsProperties.IsTraversalGroup), tag)
            getOrNull(SemanticsProperties.TraversalIndex) ?: 0f
        }
        assertTrue(index(ShellTags.PRIMARY_PANE) < index(ShellTags.SECONDARY_PANE))
        assertTrue(index(ShellTags.SECONDARY_PANE) < 0f)
    }

    @Test
    fun `Back returns to the row the screen was left by`() = ScreenshotSize.entries.forEach { size ->
        val settings = Route.Settings
        shell(size, DrillStack(Route.Home, listOf(pods))) {
            onNodeWithTag(button(pods, 1)).requestFocus()
            stack = DrillStack(Route.Home, listOf(pods, settings))
            settle()
            onNode(titleOf(ShellTags.PRIMARY_PANE)).assertIsFocused()
            stack = DrillStack(Route.Home, listOf(pods))
            settle()
            onNodeWithTag(button(pods, 1)).assertIsFocused()
        }
        shell(size, DrillStack(Route.Home, listOf(pods)), touch = true, reader = true) {
            readerIsOn(button(pods, 1))
            stack = DrillStack(Route.Home, listOf(pods, settings))
            settle()
            onNode(titleOf(ShellTags.PRIMARY_PANE)).assertIsFocused()
            readerIsOn(null)
            stack = DrillStack(Route.Home, listOf(pods))
            settle()
            onNodeWithTag(button(pods, 1)).assertIsFocused()
        }
    }

    /** The control of the detail had the focus and went with it: the list's row has it, and the keys go on working. */
    @Test
    fun `a detail that closes beside its list gives the focus back to its row`() =
        shell(ScreenshotSize.MEDIUM, DrillStack(Route.Home, listOf(pods))) {
            onNodeWithTag(button(pods, 1)).requestFocus()
            stack = DrillStack(Route.Home, listOf(pods, detail))
            settle()
            onNodeWithTag(button(detail, 0)).requestFocus()
            stack = DrillStack(Route.Home, listOf(pods))
            settle()
            onNodeWithTag(button(pods, 1)).assertIsFocused()
        }

    @Test
    fun `the palette gives the focus back to its button`() = ScreenshotSize.entries.forEach { size ->
        shell(size, DrillStack(Route.Home, listOf(pods))) {
            command().requestFocus()
            palette = true
            settle()
            onNodeWithTag("field").assertIsFocused()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            settle()
            command().assertIsFocused()
        }
        shell(size, DrillStack(Route.Home, listOf(pods)), touch = true, reader = true) {
            readerIsOn(ContextTags.COMMAND)
            palette = true
            settle()
            readerIsOn("field")
            palette = false
            settle()
            assertEquals(ContextTags.COMMAND, readerOn, "$size")
        }
    }

    @Test
    fun `the palette opened by a key gives the focus back to the row`() =
        shell(ScreenshotSize.COMPACT, DrillStack(Route.Home, listOf(pods))) {
            onNodeWithTag(button(pods, 1)).requestFocus()
            onRoot().performKeyInput { pressKey(Key.Slash) }
            settle()
            onNodeWithTag("field").assertIsFocused()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            settle()
            onNodeWithTag(button(pods, 1)).assertIsFocused()
        }

    @Test
    fun `a palette that changed the screen leaves the focus on the new title`() = ScreenshotSize.entries.forEach { size ->
        for (reader in listOf(false, true)) {
            shell(size, DrillStack(Route.Home, listOf(pods)), touch = reader, reader = reader) {
                if (reader) readerIsOn(ContextTags.COMMAND) else command().requestFocus()
                palette = true
                settle()
                if (reader) readerIsOn("field")
                stack = DrillStack(Route.Home, listOf(Route.Settings))
                palette = false
                settle()
                onNode(titleOf(ShellTags.PRIMARY_PANE)).assertIsFocused()
                if (reader) assertEquals("Settings", readerOn, "$size: not brought back to the button")
            }
        }
    }

    @Test
    fun `a picker opened from the palette gives the focus to the palette's opener`() =
        shell(ScreenshotSize.COMPACT, DrillStack(Route.Home, listOf(pods))) {
            command().requestFocus()
            palette = true
            settle()
            palette = false
            picker = true
            settle()
            assertEquals(false, there(ContextTags.COMMAND))
            picker = false
            settle()
            command().assertIsFocused()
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
                    onAllNodes(isFocused()).fetchSemanticsNodes().map {
                        it.config.getOrNull(SemanticsProperties.TestTag)
                            ?: if (SemanticsProperties.Heading in it.config) "a title" else "a control"
                    }
                }
                // The start of a pane has no semantics: with the focus there, no node is focused.
                assertTrue(stops.all { it.size == 1 }, "$size, back $back: $stops")
                assertTrue(stops.none { ShellTags.ROOT in it }, "$size, back $back: $stops")
                assertEquals(0, stops.flatten().count { it == "a title" }, "$size, back $back: $stops")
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
