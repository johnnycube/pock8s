package io.github.johnnycube.pock8s.ui.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.chips.CommandButton
import io.github.johnnycube.pock8s.ui.chips.ContextChip
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.chips.selectedRow
import io.github.johnnycube.pock8s.ui.guard.HoldToConfirmButton
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The control that has the keyboard's focus shows it with at least 3:1 against how it looks without (WCAG 2.4.13): each
 * kind of control of the app, in dark and light. Measured on the drawn pixels, around the whole control.
 */
@OptIn(ExperimentalTestApi::class)
class FocusRingTest {
    private val controls: Map<String, @Composable (Modifier) -> Unit> = mapOf(
        "row" to { Text("A row", it.fillMaxWidth().clickable {}.padding(12.dp)) },
        "selected row" to { Text("A row", it.fillMaxWidth().selectedRow(true).clickable {}.padding(12.dp)) },
        "text action" to { modifier -> TextAction({}, modifier) { Text("Show all") } },
        "row action" to { modifier -> RowAction({}, modifier) { Text("Copy check") } },
        "filled button" to { modifier -> Button({}, modifier) { Text("Open") } },
        "chip" to { modifier -> ToggleChip(false, {}, { Text("Lab") }, modifier) },
        "selected chip" to { modifier -> ToggleChip(true, {}, { Text("Lab") }, modifier) },
        "icon" to { modifier -> IconAction(Pock8sIcons.Settings, "Settings", {}, modifier) },
        "command" to { modifier -> CommandButton("Command palette", {}, modifier) },
        "context chip" to { modifier -> ContextChip("Pods", {}, modifier) { Text("po") } },
        "hold" to { modifier -> HoldToConfirmButton("Delete pod", {}, modifier) },
        "hold, not destructive" to { modifier -> HoldToConfirmButton("Scale", {}, modifier, destructive = false) },
    )

    @Composable
    private fun Controls() = Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        controls.forEach { (name, control) -> control(Modifier.testTag(name)) }
    }

    @Test
    fun theFocusIsVisibleOnEveryKindOfControl() {
        for (theme in ThemeVariant.entries) {
            runDesktopComposeUiTest(width = 400, height = 1000, testTimeout = 5.minutes) {
                setContent { Pock8sTheme(theme) { androidx.compose.material3.Surface(color = Pock8sTheme.colors.canvas) { Controls() } } }
                val plain = controls.keys.associateWith { onNodeWithTag(it).pixels() }
                for (name in controls.keys) {
                    onNodeWithTag(name).requestFocus()
                    waitForIdle()
                    val focused = onNodeWithTag(name).pixels()
                    val changed = clearlyChanged(plain.getValue(name), focused)
                    val around = 2 * (focused.width + focused.height)
                    assertTrue(changed >= around / 2, "$theme, $name: $changed pixels at 3:1, the edge has $around")
                }
            }
        }
    }

    @Test
    fun focusedControls() {
        // One window has one focus, so each kind has a picture of its own.
        for (name in listOf("row", "filled button", "selected chip", "icon", "hold")) {
            ScreenshotMatrix.capture(
                "focus-ring/${name.replace(' ', '-')}",
                sizes = listOf(io.github.johnnycube.pock8s.ui.testing.ScreenshotSize.COMPACT),
                height = 90,
                interact = { onNodeWithTag(name).requestFocus() },
            ) { Column(Modifier.padding(16.dp)) { controls.getValue(name)(Modifier.testTag(name)) } }
        }
    }

    private fun SemanticsNodeInteraction.pixels(): PixelMap = captureToImage().toPixelMap()

    private fun clearlyChanged(before: PixelMap, after: PixelMap): Int =
        (0 until after.height).sumOf { y -> (0 until after.width).count { x -> contrast(before[x, y], after[x, y]) >= 3.0 } }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}
