package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

/** At twice the font size on a 320 dp window the editor's buttons wrap to a second row: Undo and Redo stay in reach. */
@OptIn(ExperimentalTestApi::class)
class EditorToolbarLargeFontTest {
    @Test
    fun undoAndRedoStayReachableAtLargeText() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 1200,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val editor = SectionYamlEditor("a: 1\nb: 2\n", onChange = {})
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) }
            }
        }
        for (label in listOf("Collapse all", "Expand all", "Undo", "Redo")) {
            onNode(hasText(label) and hasClickAction()).assertIsDisplayed()
        }
    }

    @Test
    fun toolbarLargeFont() = ScreenshotMatrix.captureLargeFont("editor-toolbar-large-font", height = 900) {
        val editor = remember { SectionYamlEditor("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\n", onChange = {}) }
        editor.Content(Modifier.fillMaxSize())
    }
}
