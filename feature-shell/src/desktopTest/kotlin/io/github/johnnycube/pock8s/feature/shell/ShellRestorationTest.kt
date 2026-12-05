package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Rotation, resizing and split screen recreate the composition (CONTRIBUTING.md, "Testing rules"). The half-typed picker
 * query is saveable UI state; the open picker and the stack live in the ViewModel's saved state.
 */
@OptIn(ExperimentalTestApi::class)
class ShellRestorationTest {
    @Test
    fun `the picker query survives recreation`() = runDesktopComposeUiTest(
        width = 400,
        height = 860,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val recreation = RecreationTester(this)
        recreation.setContent {
            Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                ShellScreen(ShellSamples.namespacePicker, onIntent = {})
            }
        }
        onNodeWithTag(PickerTags.SEARCH).performTextInput("pay")
        recreation.recreate()
        onNodeWithTag(PickerTags.SEARCH).assertTextContains("pay")
    }

    @Test
    fun `a resized window keeps the open picker and the stack, because the ViewModel and its saved state outlive it`() {
        val harness = ShellHarness()
        val saved = SavedStateHandle()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            harness.viewModel(scope, saved).apply {
                onIntent(ShellIntent.SelectNamespace(NamespaceScope.Named("shop")))
                onIntent(ShellIntent.OpenPicker(ContextSlot.KIND))
            }
            scope.cancel()
            val recreated = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val viewModel = harness.viewModel(recreated, saved)
            runDesktopComposeUiTest(width = 1280, height = 800, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                setContent { Themed(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK)) { LiveShell(viewModel) } }
                waitForIdle()
                onNodeWithTag(PickerTags.LIST).assertExists()
                assertEquals(ContextSlot.KIND, viewModel.state.value.picker?.slot)
                assertEquals(ShellHarness.LAB.id, (viewModel.state.value.stack.top as Route.ResourceList).cluster)
            }
            recreated.cancel()
        } finally {
            scope.cancel()
        }
    }
}
