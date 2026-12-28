package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListIntent
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListScreen
import io.github.johnnycube.pock8s.feature.clusters.list.ListTags
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.ui.context.DemoTags
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The demo cluster on the cluster screens: the button that adds it, its settings and its removal. */
@OptIn(ExperimentalTestApi::class)
class DemoClusterUiTest {
    private val variants = ScreenshotSize.entries.map { ScreenshotVariant(it, ScreenshotTheme.DARK) }
    private val removal = "Removes the demo cluster from this device. You can add it again under Add a cluster. " +
        "What you changed on it stays until Android ends pock8s, and is there if you add the demo again before that."

    @Test
    fun `adding a cluster ends with the demo while it is not there`() {
        val intents = mutableListOf<AddClusterIntent>()
        val state = ClustersSamples.addChoose()
        ScreenshotMatrix.renderWindow(320, 1600, fontScale = 2f, content = { AddClusterScreen(state, onIntent = intents::add) }) {
            onNodeWithTag(DemoTags.TRY).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(listOf<AddClusterIntent>(AddClusterIntent.TryDemo), intents)
        ScreenshotMatrix.render(variants.first(), content = { AddClusterScreen(state.copy(busy = true), onIntent = {}) }) {
            onNodeWithTag(DemoTags.TRY).performScrollTo().assertIsNotEnabled()
            // The section has its own sentence, which also says why the demo asks for a fingerprint.
            onNodeWithTag(DemoTags.HINT).assertDoesNotExist()
            onNode(hasText("It is set up as a production cluster, so pock8s asks for your fingerprint", substring = true)).assertExists()
        }
        for (other in listOf(state.copy(demoOffered = false), ClustersSamples.addPaste())) {
            ScreenshotMatrix.render(variants.first(), content = { AddClusterScreen(other, onIntent = {}) }) {
                onNodeWithTag(DemoTags.TRY).assertDoesNotExist()
            }
        }
    }

    @Test
    fun `an empty list offers the demo and a list with a cluster does not`() {
        val intents = mutableListOf<ClusterListIntent>()
        val empty = ClustersSamples.emptyList(demoFailed = true)
        ScreenshotMatrix.render(variants.first(), content = { ClusterListScreen(empty, onIntent = intents::add, onBack = {}) }) {
            onNodeWithTag(DemoTags.NOT_ADDED).assertIsDisplayed()
            onNodeWithTag(DemoTags.HINT)
                .assertTextEquals("The demo is a made-up cluster inside the app. It needs no credential and no network.")
            onNodeWithTag(DemoTags.TRY).performClick()
        }
        assertEquals(listOf<ClusterListIntent>(ClusterListIntent.TryDemo), intents)
        for (state in listOf(ClustersSamples.list(), ClustersSamples.listWithDemo(), empty.copy(loaded = false))) {
            ScreenshotMatrix.render(variants.first(), content = { ClusterListScreen(state, onIntent = {}, onBack = {}) }) {
                onNodeWithTag(DemoTags.TRY).assertDoesNotExist()
            }
        }
    }

    @Test
    fun `the row of the demo says so`() = ScreenshotMatrix.render(variants.first(), content = {
        ClusterListScreen(ClustersSamples.listWithDemo(), onIntent = {}, onBack = {})
    }) {
        fun words(code: String) =
            onNodeWithTag(ListTags.row(code)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertTrue("Demo" in words("DEMO"), "${words("DEMO")}")
        assertTrue("Demo" !in words("DEV"))
    }

    /** The demo has no server, so its row names none and says nothing about the trust in one; the row of a real cluster does. */
    @Test
    fun `the row of the demo has no server and no trust mark`() {
        fun DesktopComposeUiTest.check() {
            fun said(code: String): List<String> = onNodeWithTag(ListTags.row(code)).fetchSemanticsNode().config.let { row ->
                row.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    row.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
            val marks = setOf("CA pinned", "CA not confirmed", "Insecure")
            assertTrue(said("DEMO").none { it in marks || "://" in it }, "${said("DEMO")}")
            assertTrue(said("DEV").any { it in marks } && said("DEV").any { "://" in it }, "${said("DEV")}")
        }
        val state = ClustersSamples.listWithDemo()
        for (variant in variants) {
            ScreenshotMatrix.render(variant, content = { ClusterListScreen(state, onIntent = {}, onBack = {}) }) { check() }
        }
        for (width in listOf(320, 1280)) {
            ScreenshotMatrix.renderWindow(width, 1600, fontScale = 2f, content = {
                ClusterListScreen(state, onIntent = {}, onBack = {})
            }) { check() }
        }
    }

    /** What the demo does not have is not there; what can be tried is. */
    @Test
    fun `the settings of the demo have only what it has`() {
        val state = ClustersSamples.demoSettings()
        for (variant in variants) {
            ScreenshotMatrix.render(variant, height = 2600, content = { ClusterSettingsScreen(state, onIntent = {}) }) {
                for (gone in listOf("Name", "Save name", "Server", "Identity", "Charts")) {
                    onNodeWithText(gone, useUnmergedTree = true).assertDoesNotExist()
                }
                onNode(hasText("Demo") and hasText("DEMO") and hasText("demo")).assertIsDisplayed()
                onNodeWithText("Environment").assertExists()
                onNodeWithText("The demo starts as a production cluster, so that you see every safeguard.").assertExists()
                onNodeWithText(removal).assertExists()
                onNode(hasText("credential", substring = true)).assertDoesNotExist()
            }
        }
    }

    @Test
    fun `the switch for exec and port-forward says plainly what it does`() =
        ScreenshotMatrix.render(variants.first(), height = 2600, content = {
            ClusterSettingsScreen(ClustersSamples.demoSettings(), onIntent = {})
        }) {
            onNodeWithText(
                "They then need an open write window. Turning this off asks for your fingerprint or screen lock. " +
                    "It does not apply to a production cluster: there they always count as writes.",
            ).assertExists()
        }

    @Test
    fun `the removal of the demo has words of its own`() = ScreenshotMatrix.render(variants.first(), content = {
        ClusterSettingsScreen(ClustersSamples.demoSettings(confirmRemove = true), onIntent = {})
    }) { onNodeWithText(removal).assertIsDisplayed() }
}
