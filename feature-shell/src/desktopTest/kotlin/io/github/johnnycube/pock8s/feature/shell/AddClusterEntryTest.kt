package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.johnnycube.pock8s.feature.shell.home.HomeTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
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

/** M2-6: the add-cluster flow is one tap from Home and from the cluster picker, at every width. */
class AddClusterEntryTest {
    private fun shell(size: ScreenshotSize, home: Boolean, block: DesktopComposeUiTest.(ShellViewModel) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = ShellHarness().viewModel(scope)
        if (home) viewModel.onIntent(ShellIntent.GoHome)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = { LiveShell(viewModel) }) { block(viewModel) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `Home offers adding and managing clusters`() = ScreenshotSize.entries.forEach { size ->
        shell(size, home = true) { viewModel ->
            onNodeWithTag(HomeTags.MANAGE).performClick()
            waitForIdle()
            assertEquals(Route.Clusters, viewModel.state.value.stack.top, "$size")
            viewModel.onIntent(ShellIntent.GoHome)
            waitForIdle()
            onNodeWithTag(HomeTags.ADD).performClick()
            waitForIdle()
            assertEquals(Route.ImportCluster, viewModel.state.value.stack.top, "$size")
        }
    }

    @Test
    fun `the cluster picker ends with adding a cluster`() = ScreenshotSize.entries.forEach { size ->
        shell(size, home = false) { viewModel ->
            onNodeWithTag(ContextTags.CLUSTER).performClick()
            onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(PickerTags.ADD_CLUSTER))
            onNodeWithTag(PickerTags.ADD_CLUSTER).performClick()
            waitForIdle()
            assertEquals(Route.ImportCluster, viewModel.state.value.stack.top, "$size")
            assertEquals(null, viewModel.state.value.picker, "$size")
        }
    }
}
