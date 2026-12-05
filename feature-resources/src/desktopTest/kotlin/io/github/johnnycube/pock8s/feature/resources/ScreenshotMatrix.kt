// Stand-in until ui-kit's ScreenshotMatrix is on main: same matrix (compact, medium, expanded × light, dark), then
// this file is deleted and the tests call ui-kit's version.
package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.takahirom.roborazzi.captureRoboImage

/** Window sizes of the matrix, in dp (the desktop test density is 1). One per window size class of the spec. */
enum class WindowSize(val width: Int, val height: Int) {
    COMPACT(360, 760),
    MEDIUM(720, 960),
    EXPANDED(1280, 800),
}

/** Light and dark, as every screen ships both (spec, "Status language"). */
@Composable
fun TestTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Surface(Modifier.fillMaxSize(), content = content)
    }
}

/**
 * Renders [content] in every size and theme and captures it as `<name>_<size>_<theme>.png` under
 * `src/desktopTest/screenshots`. Without the Roborazzi record or verify flag the capture is skipped and the test still
 * proves that every variant composes.
 */
@OptIn(ExperimentalTestApi::class)
fun screenshotMatrix(
    name: String,
    sizes: List<WindowSize> = WindowSize.entries,
    themes: List<Boolean> = listOf(false, true),
    content: @Composable (WindowSize) -> Unit,
) {
    for (size in sizes) {
        for (dark in themes) {
            runDesktopComposeUiTest(width = size.width, height = size.height) {
                setContent { TestTheme(dark) { content(size) } }
                waitForIdle()
                val theme = if (dark) "dark" else "light"
                onRoot().captureRoboImage("src/desktopTest/screenshots/${name}_${size.name.lowercase()}_$theme.png")
            }
        }
    }
}
