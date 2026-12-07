package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.withKeyDown
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * M3-2 acceptance: every context switch is at most two interactions at compact, medium and expanded width. Each test
 * performs exactly the interactions it counts, on the real shell over the domain-testing fakes, and checks the target
 * row is on screen without scrolling before it taps it.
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
}

/** The shell bound to its ViewModel, as the app root binds it. */
@Composable
internal fun LiveShell(viewModel: ShellViewModel) {
    val state by viewModel.state.collectAsState()
    ShellScreen(state, viewModel::onIntent)
}
