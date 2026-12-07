package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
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

/**
 * Spec, "RBAC-aware UI", in the chrome: the kind picker's counter row for the three test roles (backlog M4-3) and the
 * way to My Access, on the real shell over the domain-testing fakes at every width.
 */
class ShellAccessUiTest {
    private fun shell(size: ScreenshotSize, role: AccessRole, block: DesktopComposeUiTest.(ShellHarness, ShellViewModel) -> Unit) {
        val harness = ShellHarness()
        // LAB opens in its context's namespace, `default`.
        harness.sessions.session(ShellHarness.LAB.id).actAs(role, "default")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = { LiveShell(viewModel) }) {
                block(harness, viewModel)
            }
        } finally {
            scope.cancel()
        }
    }

    private fun DesktopComposeUiTest.scrollTo(tag: String) {
        onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(tag))
    }

    private fun kindRow(type: ResourceType): String =
        PickerTags.row(SectionKind.ALL, PickerValue.Kind(type.groupKind))

    @Test
    fun `cluster-admin has no counter row`() = ScreenshotSize.entries.forEach { size ->
        shell(size, AccessRoles.clusterAdmin) { _, _ ->
            onNodeWithTag(ContextTags.KIND).performClick()
            scrollTo(kindRow(Fixtures.secrets))
            onNodeWithTag(kindRow(Fixtures.secrets)).assertIsDisplayed()
            assertEquals(0, onAllNodesWithTag(PickerTags.RESTRICTED).fetchSemanticsNodes().size, "$size")
        }
    }

    @Test
    fun `the viewer's restricted kinds are one tap behind the last row with a lock and open so the server answers`() =
        ScreenshotSize.entries.forEach { size ->
            shell(size, AccessRoles.namespaceViewer) { _, viewModel ->
                onNodeWithTag(ContextTags.KIND).performClick()
                assertEquals(0, onAllNodesWithTag(kindRow(Fixtures.secrets)).fetchSemanticsNodes().size, "$size: hidden before the tap")
                scrollTo(PickerTags.RESTRICTED)
                onNodeWithText("3 kinds restricted by RBAC").assertIsDisplayed()

                onNodeWithTag(PickerTags.RESTRICTED).performClick()

                scrollTo(kindRow(Fixtures.secrets))
                val locked = SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription,
                    listOf("Restricted: no permission to list this kind"),
                )
                // What the app knows may be a minute old: the row is not a dead end. It opens the list, and the list
                // shows what the server says now.
                onNodeWithTag(kindRow(Fixtures.secrets)).assertIsDisplayed().assertIsEnabled().assert(locked)
                onNodeWithTag(kindRow(Fixtures.secrets)).performClick()
                waitForIdle()
                assertEquals(0, onAllNodesWithTag(PickerTags.LIST).fetchSemanticsNodes().size, "$size: the picker closed")
                assertEquals(Fixtures.secrets.groupKind, viewModel.state.value.bar.kind?.kind, "$size")
                val secrets = Route.ResourceList(ShellHarness.LAB.id, Fixtures.secrets.groupKind, NamespaceScope.Named("default"))
                assertEquals(secrets, viewModel.state.value.stack.top, "$size")
            }
        }

    @Test
    fun `the narrow role keeps eight kinds behind the counter`() = shell(ScreenshotSize.COMPACT, AccessRoles.narrow) { _, _ ->
        onNodeWithTag(ContextTags.KIND).performClick()
        scrollTo(PickerTags.RESTRICTED)
        onNodeWithText("8 kinds restricted by RBAC").assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(kindRow(Fixtures.services)).fetchSemanticsNodes().size)
        onNodeWithTag(kindRow(Fixtures.pods)).assertExists()
    }

    @Test
    fun `a typed name finds a restricted kind behind the counter instead of saying nothing matches`() =
        shell(ScreenshotSize.COMPACT, AccessRoles.namespaceViewer) { _, _ ->
            onNodeWithTag(ContextTags.KIND).performClick()
            onNodeWithTag(PickerTags.SEARCH).performTextInput("secr")
            waitForIdle()
            onNodeWithText("1 kind restricted by RBAC").assertIsDisplayed()
            assertEquals(0, onAllNodes(hasText("Nothing matches", substring = true)).fetchSemanticsNodes().size)
            onNodeWithTag(PickerTags.RESTRICTED).performClick()
            onNodeWithTag(kindRow(Fixtures.secrets)).assertIsDisplayed()
            assertEquals(0, onAllNodesWithTag(kindRow(Fixtures.nodes)).fetchSemanticsNodes().size)
        }

    @Test
    fun `the namespace and kind pickers lead to my access at every width`() = ScreenshotSize.entries.forEach { size ->
        for (chip in listOf(ContextTags.NAMESPACE, ContextTags.KIND)) {
            shell(size, AccessRoles.namespaceViewer) { _, viewModel ->
                onNodeWithTag(chip).performClick()
                scrollTo(PickerTags.MY_ACCESS)
                onNodeWithTag(PickerTags.MY_ACCESS).assert(hasAnyDescendant(hasText("default")) or hasText("default"))
                onNodeWithTag(PickerTags.MY_ACCESS).performClick()
                waitForIdle()
                assertEquals(Route.Access(ShellHarness.LAB.id, "default"), viewModel.state.value.stack.top, "$size $chip")
                assertEquals(0, onAllNodesWithTag(PickerTags.LIST).fetchSemanticsNodes().size, "$size $chip: the picker closed")
            }
        }
    }

    /** My Access is about one cluster and one namespace: the cluster picker, which chooses between clusters, has no row for it. */
    @Test
    fun `the cluster picker does not offer my access`() = ScreenshotSize.entries.forEach { size ->
        shell(size, AccessRoles.namespaceViewer) { _, _ ->
            onNodeWithTag(ContextTags.CLUSTER).performClick()
            waitForIdle()
            onNodeWithTag(PickerTags.LIST).assertIsDisplayed()
            assertEquals(0, onAllNodesWithTag(PickerTags.MY_ACCESS).fetchSemanticsNodes().size, "$size")
            assertEquals(0, onAllNodesWithTag(PickerTags.RESTRICTED).fetchSemanticsNodes().size, "$size")
        }
    }
}
