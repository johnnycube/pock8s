package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.feature.shell.home.HomeScreen
import io.github.johnnycube.pock8s.feature.shell.home.HomeTags
import io.github.johnnycube.pock8s.ui.layout.LocalScreenEdges
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Home and the question of another app keep their last entry and their buttons clear of a tablet's taskbar. */
@OptIn(ExperimentalTestApi::class)
class TaskbarTest {
    @Test
    fun `the last cluster of Home scrolls clear of a floating taskbar`() {
        val clusters = (1..20).map { number ->
            val badge = ShellBadges.cluster(ShellHarness.LAB).copy(id = ClusterId("lab-$number"), code = "L$number")
            ClusterRow(badge, "https://lab-$number.example.com:6443", active = false)
        }
        assertRoomForTheTaskbar(hasTestTag(HomeTags.LIST), margin = 16.dp, inside = 1.dp) { HomeScreen(clusters, true, onIntent = {}) }
    }

    private fun prompt(choices: Int) = ShellSamples.home.copy(
        openCluster = OpenClusterPrompt.Chooser(
            servers = listOf("https://lab.example.com:6443"),
            clusters = (1..choices).map { number ->
                val badge = ShellBadges.cluster(ShellHarness.LAB).copy(id = ClusterId("lab-$number"), code = "L$number")
                OpenClusterChoice(badge, "https://lab.example.com:6443", CredentialKind.TOKEN)
            },
            closesWork = false,
        ),
    )

    /** A tablet whose taskbar stays, and tells the app its height. */
    private fun asked(choices: Int, bar: Int, block: DesktopComposeUiTest.() -> Unit) = ScreenshotMatrix.renderWindow(1280, 800, content = {
        CompositionLocalProvider(LocalScreenEdges provides WindowInsets(top = 24.dp, bottom = bar.dp)) {
            ShellScreen(prompt(choices), onIntent = {})
        }
    }, block = block)

    @Test
    fun `the buttons of a long question stand above the taskbar`() = asked(choices = 20, bar = 56) {
        val button = onNodeWithTag(OpenClusterTags.STAY).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(button.bottom <= 744.dp, "the button ends at ${button.bottom}")
    }

    /** The taskbar is far below it. With the bar in Android's own insets: `DialogAboveTaskbarTest` of the app. */
    @Test
    fun `a short question has no blank strip under its buttons`() {
        val strips = listOf(0, 56).map { bar ->
            var strip = 0
            asked(choices = 1, bar = bar) {
                val button = onNodeWithTag(OpenClusterTags.STAY).assertIsDisplayed().getUnclippedBoundsInRoot().bottom.value.toInt()
                val drawn = onRoot().captureToImage().toPixelMap()
                val ground = drawn[640, button + 2]
                strip = (button + 2 until 800).takeWhile { drawn[640, it] == ground }.size
            }
            strip
        }
        assertTrue(strips[0] in 1..20, "the panel ends ${strips[0]} below its buttons")
        assertEquals(strips[0], strips[1])
    }
}
