package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import io.github.johnnycube.pock8s.domain.model.GroupKind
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

/** The palette with its keyboard: it opens focused, Enter runs the line, Tab completes, a token inserts grammar. */
class PaletteUiTest {
    private fun palette(size: ScreenshotSize, block: DesktopComposeUiTest.(PaletteHarness, PaletteViewModel) -> Unit) {
        val harness = PaletteHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = {
                val state by viewModel.state.collectAsState()
                PaletteScreen(state, viewModel::onIntent)
            }) { block(harness, viewModel) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `typing deploy and Enter goes to deployments at every width`() = ScreenshotSize.entries.forEach { size ->
        palette(size) { harness, _ ->
            onNodeWithTag(PaletteTags.INPUT).assertIsFocused()
            onNodeWithTag(PaletteTags.INPUT).performTextInput("deploy")
            waitForIdle()
            onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(GroupKind.DEPLOYMENT, harness.navigation.state(harness.lab.id).value.kind, "$size")
        }
    }

    @Test
    fun `Tab completes the highlighted kind`() = palette(ScreenshotSize.EXPANDED) { _, viewModel ->
        onNodeWithTag(PaletteTags.INPUT).performTextInput("dep")
        waitForIdle()
        onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertEquals("deployments.apps ", viewModel.state.value.input)
    }

    @Test
    fun `a token inserts grammar on touch screens`() = palette(ScreenshotSize.COMPACT) { _, viewModel ->
        onNodeWithTag(PaletteTags.INPUT).performTextInput("po")
        waitForIdle()
        onNodeWithTag(PaletteTags.token("-A")).performClick()
        waitForIdle()
        assertEquals("po -A", viewModel.state.value.input)
    }
}
