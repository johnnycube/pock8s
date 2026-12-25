package io.github.johnnycube.pock8s.ui.chips

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class IconSizeTest {
    /** A bar over the whole width of its icon, so the drawn width is the icon's. */
    private val bar = ImageVector.Builder("bar", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
        moveTo(0f, 11f)
        lineTo(24f, 11f)
        lineTo(24f, 13f)
        lineTo(0f, 13f)
        close()
    }.build()

    @Test
    fun anIconActionsIconGrowsWithTheTextAndStaysInItsTarget() = listOf(
        1f to 22,
        1.5f to 33,
        2f to 40,
        3f to 40,
    ).forEach { (scale, expected) ->
        ScreenshotMatrix.renderWindow(200, 200, fontScale = scale, content = {
            IconAction(bar, "Bar", onClick = {}, modifier = Modifier.testTag("action"), tint = Color.Red)
        }) {
            val target = onNodeWithTag("action").getUnclippedBoundsInRoot()
            assertEquals(48.dp, target.width, "at $scale")
            assertEquals(48.dp, target.height, "at $scale")
            val pixels = onNodeWithTag("action").captureToImage().toPixelMap()
            val drawn = (0 until pixels.width).count { pixels[it, pixels.height / 2].let { c -> c.red > 0.8f && c.green < 0.3f } }
            assertEquals(expected, drawn, "at $scale")
        }
    }
}
