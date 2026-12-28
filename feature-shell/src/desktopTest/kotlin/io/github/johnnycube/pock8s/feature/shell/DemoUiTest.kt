package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.shell.home.HomeIntent
import io.github.johnnycube.pock8s.feature.shell.home.HomeSamples
import io.github.johnnycube.pock8s.feature.shell.home.HomeScreen
import io.github.johnnycube.pock8s.feature.shell.home.HomeState
import io.github.johnnycube.pock8s.feature.shell.home.HomeTags
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.context.DemoTags
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The demo cluster in the shell: offered on an empty Home, and said in words wherever it is shown. */
@OptIn(ExperimentalTestApi::class)
class DemoUiTest {
    private val variants = ScreenshotSize.entries.map { ScreenshotVariant(it, ScreenshotTheme.DARK) }
    private val band = "Demo: a made-up cluster. Nothing leaves this device."

    private fun shell(
        state: ShellState,
        variant: ScreenshotVariant = variants.first(),
        keyboard: WindowInsets = WindowInsets(),
        block: DesktopComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.render(variant, content = {
        ShellScreen(state, onIntent = {}, keyboard = keyboard, routeContent = { Box(Modifier.fillMaxSize()) })
    }, block = block)

    private fun emptyHome(
        state: HomeState,
        onHome: (HomeIntent) -> Unit = {},
        fontScale: Float = 1f,
        block: DesktopComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.renderWindow(320, 640, fontScale = fontScale, content = {
        HomeScreen(emptyList(), true, onIntent = {}, home = state, onHomeIntent = onHome)
    }, block = block)

    @Test
    fun `an empty Home offers the demo after Import`() {
        val intents = mutableListOf<HomeIntent>()
        emptyHome(HomeState(), intents::add) {
            onNodeWithTag(DemoTags.TRY).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            assertTrue(tabTo(HomeTags.IMPORT), "Import is reached with Tab")
            press(Key.Tab)
            onNodeWithTag(DemoTags.TRY).assertIsFocused()
            press(Key.Enter)
        }
        assertEquals(listOf<HomeIntent>(HomeIntent.TryDemo), intents)
    }

    /** At twice the font on a small phone the content scrolls, and the button and what it says are whole. */
    @Test
    fun `a demo that could not be added is said under its button`() = emptyHome(HomeState(demoFailed = true), fontScale = 2f) {
        onNodeWithTag(DemoTags.TRY).performScrollTo().assertIsDisplayed()
        onNodeWithTag(DemoTags.NOT_ADDED).performScrollTo().assertIsDisplayed()
            .assertTextEquals("The demo cluster could not be added. Try again.")
    }

    /** A user who has never heard of the demo reads what it is before the button, and so does a screen reader. */
    @Test
    fun `an empty Home says what the demo is before its button`() = emptyHome(HomeState(), fontScale = 2f) {
        val hint = onNodeWithTag(DemoTags.HINT).performScrollTo().assertIsDisplayed()
            .assertTextEquals("The demo is a made-up cluster inside the app. It needs no credential and no network.")
            .fetchSemanticsNode().positionInRoot.y
        assertTrue(hint < onNodeWithTag(DemoTags.TRY).fetchSemanticsNode().positionInRoot.y)
    }

    @Test
    fun `Home with a cluster does not offer it`() = ScreenshotMatrix.render(variants.first(), content = {
        HomeScreen(HomeSamples.shell(null).clusters, true, onIntent = {}, home = HomeSamples.healthy)
    }) { onNodeWithTag(DemoTags.TRY).assertDoesNotExist() }

    /** One stop to read, and no live region: it does not change, so it interrupts nothing. */
    @Test
    fun `the band stands above the screens of the demo alone`() {
        for (variant in variants) {
            for (demo in listOf(ShellSamples.demoShown, ShellSamples.demoDetail)) {
                shell(demo, variant) {
                    onNodeWithTag(ShellTags.DEMO_BAND).assertIsDisplayed()
                    val said = onNodeWithText(band).assertIsDisplayed().fetchSemanticsNode()
                    assertNull(said.config.getOrNull(SemanticsProperties.LiveRegion))
                }
            }
            for (other in listOf(ShellSamples.listShown, ShellSamples.detailShown, ShellSamples.demoHome, ShellSamples.emptyHome)) {
                shell(other, variant) { onNodeWithTag(ShellTags.DEMO_BAND).assertDoesNotExist() }
            }
        }
    }

    /** On a phone the keyboard covers the dock and the word in its chip, so the band has to stay, clear of the keyboard. */
    @Test
    fun `the band stays while the keyboard is open`() {
        for (variant in variants) {
            shell(ShellSamples.demoShown, variant, keyboard = WindowInsets(bottom = 320.dp)) {
                val said = onNodeWithText(band).assertIsDisplayed().fetchSemanticsNode()
                assertTrue(said.boundsInRoot.bottom <= variant.size.height - 320, "$variant: ${said.boundsInRoot}")
            }
        }
    }

    /** In the dock of a phone the word gives way to the rest, but only under the band: Home has none, so there it stays. */
    @Test
    fun `the word in the dock gives way only where the band says it`() {
        fun chip(state: ShellState, width: Int): Float {
            var chip = 0f
            val busy = state.copy(bar = state.bar.copy(activityCount = 1))
            ScreenshotMatrix.renderWindow(width, 720, content = {
                ShellScreen(busy, onIntent = {}, routeContent = { Box(Modifier.fillMaxSize()) })
            }) {
                chip = onNodeWithTag(ContextTags.CLUSTER).fetchSemanticsNode().boundsInRoot.width
                assertSaysDemo(ContextTags.CLUSTER)
            }
            return chip
        }
        val whole = chip(ShellSamples.demoShown, 590)
        assertTrue(chip(ShellSamples.demoShown, 360) < whole)
        assertEquals(whole, chip(ShellSamples.demoHome, 360))
    }

    @Test
    fun `a phone held sideways has no band and still says Demo`() = ScreenshotMatrix.renderSideways(ScreenshotTheme.DARK, {
        ShellScreen(ShellSamples.demoShown, onIntent = {}, routeContent = { Box(Modifier.fillMaxSize()) })
    }) {
        onNodeWithTag(ShellTags.DEMO_BAND).assertDoesNotExist()
        assertSaysDemo(ContextTags.CLUSTER)
    }

    /** Its keyboard leaves a line or two, which are the screen's. */
    @Test
    fun `a phone held sideways has no band above its keyboard`() = ScreenshotMatrix.renderSideways(ScreenshotTheme.DARK, {
        val keyboard = WindowInsets(bottom = 251.dp)
        ShellScreen(ShellSamples.demoShown, onIntent = {}, keyboard = keyboard, routeContent = { Box(Modifier.fillMaxSize()) })
    }) { onNodeWithTag(ShellTags.DEMO_BAND).assertDoesNotExist() }

    /** Under a sheet a screen reader does not walk on into the band. */
    @Test
    fun `the band is silent under a sheet`() = shell(ShellSamples.demoPicker) {
        onNodeWithText(band).assertDoesNotExist()
    }

    @Test
    fun `the row of the demo on Home says so`() {
        val home = ShellSamples.demoHome
        for (variant in variants) {
            ScreenshotMatrix.render(variant, content = { HomeScreen(home.clusters, true, onIntent = {}, home = HomeSamples.withDemo) }) {
                assertTrue("Demo" in words(HomeTags.cluster("DEMO")), "${words(HomeTags.cluster("DEMO"))}")
                assertTrue("Demo" !in words(HomeTags.cluster("LAB")))
            }
        }
    }

    /** The demo has no server: its row names none, also not where the row of a real cluster does. */
    @Test
    fun `the row of the demo on Home names no server`() {
        val clusters = ShellSamples.demoHome.clusters
        for (variant in variants) {
            for (home in listOf(HomeSamples.withDemo, HomeState())) {
                ScreenshotMatrix.render(variant, content = { HomeScreen(clusters, true, onIntent = {}, home = home) }) {
                    assertTrue(words(HomeTags.cluster("DEMO")).none { "://" in it }, "$variant: ${words(HomeTags.cluster("DEMO"))}")
                    // Not checked yet, a real cluster says which server it is.
                    if (home == HomeState()) assertTrue(words(HomeTags.cluster("LAB")).any { "://" in it })
                }
            }
        }
    }

    private fun DesktopComposeUiTest.words(tag: String): List<String> =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun DesktopComposeUiTest.assertSaysDemo(tag: String) {
        val said = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue(said.startsWith("Demo cluster DEMO demo, "), said)
    }

    private fun DesktopComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun DesktopComposeUiTest.tabTo(tag: String): Boolean = (1..10).any {
        press(Key.Tab)
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
    }
}
