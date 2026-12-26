package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.withKeyDown
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContent
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContents
import io.github.johnnycube.pock8s.feature.shell.picker.PickerRow
import io.github.johnnycube.pock8s.feature.shell.picker.PickerSection
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
import io.github.johnnycube.pock8s.feature.shell.picker.WriteWindowRow
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.clipboard.LocalTextCopier
import io.github.johnnycube.pock8s.ui.clipboard.TextCopier
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.standsOnOneLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Every context switch is at most two interactions at compact, medium and expanded width. Each test performs exactly
 * the interactions it counts, on the real shell over the domain-testing fakes, and checks the target row is on screen
 * without scrolling before it taps it.
 */
class ShellUiTest {
    private fun shell(size: ScreenshotSize, block: DesktopComposeUiTest.(ShellHarness) -> Unit) {
        val harness = ShellHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = { LiveShell(viewModel) }) { block(harness) }
        } finally {
            scope.cancel()
        }
    }

    private fun DesktopComposeUiTest.tapRow(section: SectionKind, value: PickerValue) {
        onNodeWithTag(PickerTags.row(section, value)).assertIsDisplayed().performClick()
    }

    private fun bar(harness: ShellHarness) = harness.navigation.state(ShellHarness.LAB.id).value

    private val payments = PickerValue.Namespace(NamespaceScope.Named("payments"))
    private val deployments = PickerValue.Kind(GroupKind.DEPLOYMENT)

    /** The dock reads like the `:` command and k9s: kind first, then namespace (`:deploy shop`). */
    @Test
    fun `the dock shows the kind before the namespace`() = listOf(ScreenshotSize.COMPACT, ScreenshotSize.MEDIUM).forEach { size ->
        shell(size) {
            val kind = onNodeWithTag(ContextTags.KIND).getUnclippedBoundsInRoot()
            val namespace = onNodeWithTag(ContextTags.NAMESPACE).getUnclippedBoundsInRoot()
            assertTrue(kind.right <= namespace.left, "$size: kind at ${kind.left}..${kind.right}, namespace at ${namespace.left}")
        }
    }

    @Test
    fun `namespace in two taps at every width`() = ScreenshotSize.entries.forEach { size ->
        shell(size) { harness ->
            onNodeWithTag(ContextTags.NAMESPACE).performClick()
            tapRow(SectionKind.ALL, payments)
            waitForIdle()
            assertEquals(NamespaceScope.Named("payments"), bar(harness).namespace, "$size")
        }
    }

    @Test
    fun `kind in two taps at every width`() = ScreenshotSize.entries.forEach { size ->
        shell(size) { harness ->
            onNodeWithTag(ContextTags.KIND).performClick()
            tapRow(SectionKind.ALL, deployments)
            waitForIdle()
            assertEquals(GroupKind.DEPLOYMENT, bar(harness).kind, "$size")
        }
    }

    @Test
    fun `cluster in two taps at every width`() = ScreenshotSize.entries.forEach { size ->
        shell(size) { harness ->
            onNodeWithTag(ContextTags.CLUSTER).performClick()
            tapRow(SectionKind.ALL, PickerValue.Cluster(ShellHarness.STAGING.id))
            waitForIdle()
            assertEquals(ShellHarness.STAGING.id, harness.navigation.selection.value.active, "$size")
        }
    }

    private val environments = mapOf(ShellHarness.PROD to "Production", ShellHarness.STAGING to "Staging", ShellHarness.LAB to "Lab")

    /** What a screen reader hears of the row [tag]: its texts and descriptions, merged into one stop. */
    private fun DesktopComposeUiTest.heard(tag: String): List<String> = onNodeWithTag(tag).fetchSemanticsNode().config.let { row ->
        row.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + row.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    /** The square's pattern alone is not readable for everybody: the word stands beside it, as it does in a wide list. */
    @Test
    fun `a cluster's row in the picker writes its environment`() = ScreenshotSize.entries.forEach { size ->
        shell(size) {
            onNodeWithTag(ContextTags.CLUSTER).performClick()
            for ((cluster, word) in environments) {
                val row = hasTestTag(PickerTags.row(SectionKind.ALL, PickerValue.Cluster(cluster.id)))
                onNode(hasText(word) and hasAnyAncestor(row), useUnmergedTree = true).assertIsDisplayed()
            }
        }
    }

    @Test
    fun `the environment is said once in a cluster's row`() = shell(ScreenshotSize.COMPACT) {
        onNodeWithTag(ContextTags.CLUSTER).performClick()
        for ((cluster, word) in environments) {
            val heard = heard(PickerTags.row(SectionKind.ALL, PickerValue.Cluster(cluster.id)))
            assertEquals(1, heard.sumOf { it.split(", ").count { part -> part == word } }, "$heard")
        }
    }

    @Test
    fun `no environment word is cut in large text`() {
        val development = Fixtures.cluster(id = "dev", name = "dev-eu-1", code = "DEV", environment = Environment.DEVELOPMENT)
        val picker = PickerContents.clusters(environments.keys.toList() + development, active = development.id, previous = null)
        val state = ShellSamples.listShown.copy(picker = picker)
        ScreenshotMatrix.renderWindow(320, 1900, fontScale = 2f, content = { ShellScreen(state, onIntent = {}) }) {
            for (word in environments.values + "Development") {
                val nodes = onAllNodes(hasText(word) and hasAnyAncestor(hasTestTag(PickerTags.LIST)), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                assertTrue(nodes.isNotEmpty(), word)
                nodes.forEach { assertTrue(it.standsOnOneLine(), word) }
            }
        }
    }

    @Test
    fun `the rail switches cluster and kind in one tap on expanded windows`() = shell(ScreenshotSize.EXPANDED) { harness ->
        onNodeWithTag(ContextTags.railKind("deploy")).performClick()
        waitForIdle()
        assertEquals(GroupKind.DEPLOYMENT, bar(harness).kind)
        onNodeWithTag(ContextTags.railCluster("PRD")).performClick()
        waitForIdle()
        assertEquals(ShellHarness.PROD.id, harness.navigation.selection.value.active)
    }

    @Test
    fun `a switch replaces the pane with the list of the new context`() = shell(ScreenshotSize.COMPACT) { harness ->
        onNodeWithTag(ContextTags.KIND).performClick()
        tapRow(SectionKind.ALL, deployments)
        waitForIdle()
        onNodeWithTag(ShellTags.PRIMARY_PANE).assertIsDisplayed()
        assertEquals(GroupKind.DEPLOYMENT, bar(harness).kind)
    }

    @Test
    fun `right click on a chip does what a long press does and goes to the previous value`() = shell(ScreenshotSize.EXPANDED) { harness ->
        onNodeWithTag(ContextTags.railKind("deploy")).performClick()
        onNodeWithTag(ContextTags.railKind("svc")).performClick()
        waitForIdle()
        onNodeWithTag(ContextTags.KIND).performMouseInput { rightClick() }
        waitForIdle()
        assertEquals(GroupKind.DEPLOYMENT, bar(harness).kind)
    }

    @Test
    fun `the k9s keys reach the shell`() {
        val harness = ShellHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = { LiveShell(viewModel) }) {
                onNodeWithTag(ShellTags.ROOT).performKeyInput { pressKey(Key.Zero) }
                waitForIdle()
                assertEquals(NamespaceScope.All, harness.navigation.state(ShellHarness.LAB.id).value.namespace)
                assertEquals(Route.ResourceList(ShellHarness.LAB.id, GroupKind.POD, NamespaceScope.All), viewModel.state.value.stack.top)

                onNodeWithTag(ShellTags.ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
                waitForIdle()
                assertNotNull(viewModel.state.value.palette)
                onNodeWithTag(ShellTags.ROOT).performKeyInput { pressKey(Key.Escape) }
                waitForIdle()
                assertEquals(null, viewModel.state.value.palette)

                onNodeWithTag(ShellTags.ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Three) } }
                waitForIdle()
                assertEquals(ShellHarness.STAGING.id, harness.navigation.selection.value.active)
            }
        } finally {
            scope.cancel()
        }
    }

    /** Esc is the keyboard's Back: on a list a tapped label filtered it drops the filter first and stays on the list. */
    @Test
    fun `Esc on a list a tapped label filtered drops the filter first`() {
        val harness = ShellHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        val list = Route.ResourceList(ShellHarness.LAB.id, GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"))
        val api = Route.Detail(ShellHarness.LAB.id, ObjectRef(GroupKind.DEPLOYMENT, "shop", "api"))
        try {
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = { LiveShell(viewModel) }) {
                viewModel.navigator.reset(list)
                viewModel.navigator.drill(api)
                viewModel.navigator.drill(list.copy(labelFilter = LabelSelector.of("team=shop")))
                waitForIdle()

                onNodeWithTag(ShellTags.ROOT).performKeyInput { pressKey(Key.Escape) }
                waitForIdle()
                assertEquals(DrillStack(list, listOf(api, list)), viewModel.state.value.stack)

                onNodeWithTag(ShellTags.ROOT).performKeyInput { pressKey(Key.Escape) }
                waitForIdle()
                assertEquals(DrillStack(list, listOf(api)), viewModel.state.value.stack)
            }
        } finally {
            scope.cancel()
        }
    }

    /** Back closes what is open over the screen. */
    @Test
    fun `system back closes a picker and another app's question`() {
        val question = OpenClusterPrompt.NotFound(listOf("https://10.0.0.1:6443"))
        listOf(
            ShellSamples.kindPicker to ShellIntent.ClosePicker,
            ShellSamples.listShown.copy(openCluster = question) to ShellIntent.DismissOpenCluster,
        ).forEach { (state, closes) ->
            val back = BackTester()
            val sent = mutableListOf<ShellIntent>()
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
                back.Provide { ShellScreen(state, onIntent = { sent += it }) }
            }) {
                assertTrue(back.press())
                assertEquals(closes, sent.last())
            }
        }
    }

    /** The breadcrumb grows with the font and its lines; the popover opens under it and not over the chip that opened it. */
    @Test
    fun `a picker opens under the breadcrumb at every font size`() = listOf(1f, 2f).forEach { fontScale ->
        ScreenshotMatrix.renderWindow(1280, 800, fontScale = fontScale, content = {
            ShellScreen(ShellSamples.namespacePickerOverCrumbs, onIntent = {})
        }) {
            // The open picker closes the breadcrumb off for a screen reader; the unmerged tree still has it.
            val chip = onNodeWithTag(ContextTags.NAMESPACE, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val crumb = onNodeWithText("gateway-7d9f8", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val search = onNodeWithTag(PickerTags.SEARCH).getUnclippedBoundsInRoot()
            assertTrue(search.top > chip.bottom, "at $fontScale the field begins at ${search.top}, the chip ends at ${chip.bottom}")
            assertTrue(search.top > crumb.bottom, "at $fontScale the field begins at ${search.top}, the crumbs end at ${crumb.bottom}")
        }
    }

    /**
     * Regression: with favourites, a previous cluster and four clusters the picker opened at its lower end, and the
     * write window's row was above what one could see.
     */
    @Test
    fun `the cluster picker shows the write window and the active cluster as it opens`() {
        val names = listOf("homelab", "staging", "prod", "north")
        val rows = names.mapIndexed { index, name ->
            PickerRow(
                PickerValue.Cluster(ClusterId(name)),
                label = name,
                detail = "https://$name.example.com:6443",
                selected = index == 0,
                favourite = index < 2,
            )
        }
        val sections = listOf(
            PickerSection(SectionKind.PREVIOUS, listOf(rows[2])),
            PickerSection(SectionKind.FAVOURITES, rows.take(2)),
            PickerSection(SectionKind.ALL, rows),
        )
        val content = PickerContent(ContextSlot.CLUSTER, sections, writeWindow = WriteWindowRow(ClusterId("homelab"), "LAB", left = null))
        ScreenshotSize.entries.forEach { size ->
            // Low enough that the rows of the four clusters do not fit.
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), height = 640, content = {
                ShellScreen(ShellSamples.listShown.copy(picker = content), onIntent = {})
            }) {
                onNodeWithTag(PickerTags.WRITE_WINDOW).assertIsDisplayed()
                onNodeWithTag(PickerTags.row(SectionKind.FAVOURITES, rows[0].value)).assertIsDisplayed()
            }
        }
    }

    /** The active cluster may be there after the picker opened. Typing hides the active one's row and must not scroll later. */
    @Test
    fun `the cluster picker opens at the active cluster also when it comes later`() {
        val clusters = (1..30).map { Fixtures.cluster(id = "c$it", name = "cluster-$it") }
        fun shown(from: Int) = ShellSamples.listShown.copy(
            picker = PickerContents.clusters(clusters.drop(from), active = ClusterId("c1"), previous = null),
        )
        val active = PickerTags.row(SectionKind.ALL, PickerValue.Cluster(ClusterId("c1")))
        var state by mutableStateOf(shown(1))
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            ShellScreen(state, onIntent = {})
        }) {
            state = shown(0)
            waitForIdle()
            onNodeWithTag(active).assertIsDisplayed()

            val far = PickerTags.row(SectionKind.ALL, PickerValue.Cluster(ClusterId("c9")))
            onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(far))
            state = shown(10)
            waitForIdle()
            state = shown(0)
            waitForIdle()
            onNodeWithTag(active).assertDoesNotExist()
        }
    }

    /** The placeholder rows stand above the names, and the place of a row counts them. */
    @Test
    fun `the cluster picker opens at the active cluster below placeholder rows`() {
        val clusters = (1..30).map { Fixtures.cluster(id = "c$it", name = "cluster-$it") }
        val content = PickerContents.clusters(clusters, active = ClusterId("c15"), previous = null)
        var state by mutableStateOf(ShellSamples.listShown.copy(picker = content.copy(sections = emptyList(), loading = true)))
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), height = 520, content = {
            ShellScreen(state, onIntent = {})
        }) {
            waitForIdle()
            val active = PickerTags.row(SectionKind.ALL, PickerValue.Cluster(ClusterId("c15")))
            listOf(true, false).forEach { loading ->
                state = ShellSamples.listShown.copy(picker = content.copy(loading = loading))
                waitForIdle()
                onNodeWithTag(active).assertIsDisplayed()
            }
        }
    }

    /** Whatever screen copies: Android refused the text, so nothing may look as if it had been copied. */
    @Test
    fun `a copy that Android refused is said in the shell's notice`() = ScreenshotSize.entries.forEach { size ->
        val harness = ShellHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = {
                CompositionLocalProvider(LocalTextCopier provides TextCopier { _, _ -> false }) {
                    val state by viewModel.state.collectAsState()
                    ShellScreen(state, viewModel::onIntent) {
                        val copy = rememberCopyText()
                        Button(onClick = { copy("a long log") }) { Text("Copy all") }
                    }
                }
            }) {
                onNodeWithTag(ShellTags.NOTICE).assertDoesNotExist()
                onNodeWithText("Copy all").performClick()
                waitForIdle()
                onNode(hasText("Nothing was copied", substring = true) and hasAnyAncestor(hasTestTag(ShellTags.NOTICE))).assertIsDisplayed()
            }
        } finally {
            scope.cancel()
        }
    }
}

/** The shell bound to its ViewModel, as the app root binds it. */
@Composable
internal fun LiveShell(viewModel: ShellViewModel) {
    val state by viewModel.state.collectAsState()
    ShellScreen(state, viewModel::onIntent)
}
