package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class TerminalIdentityTest {
    /** Only the coloured square says on this screen that the shell runs in production, so a screen reader says it too. */
    @Test
    fun theStripNamesTheEnvironmentWithTheClustersCode() {
        val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
        val (columns, rows) = TerminalFixtures.size(variant)
        ScreenshotMatrix.render(variant, content = {
            TerminalScreen(TerminalFixtures.needsWindow(), TerminalFixtures.shell(columns, rows), onIntent = {})
        }) {
            onNode(hasContentDescription("Production") and hasText("PRD")).assertExists()
        }
    }
}
