package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.reveal.REVEAL_HIDE_TAG
import io.github.johnnycube.pock8s.feature.detail.reveal.revealCopyTag
import io.github.johnnycube.pock8s.feature.detail.reveal.revealValueTag
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_LIST_TAG
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Second device walk: with a sealed Secret and the keyboard open on a phone, the editor shrank to no line, and at twice
 * the font size a shown value sat out of view in the panel's own scroll. The panel takes at most a third of the height
 * it shares with the editor and folds to its header when that height is low, as with the keyboard open.
 */
@OptIn(ExperimentalTestApi::class)
class ApplySealedLayoutTest {
    private fun DesktopComposeUiTest.header() = onNodeWithTag(APPLY_SEALED_HEADER_TAG)

    private fun says(state: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)

    private fun DesktopComposeUiTest.heightDp(tag: String): Float =
        onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.height / density.density

    @Test
    fun withTheKeyboardOpenThePanelFoldsToItsHeaderAndTheEditorKeepsItsLines() = uiTest(compactLight) {
        val live = ApplyFixtures.sealed().apply { viewModel.onIntent(ApplyIntent.DismissClearClipboard) }
        setContent { Themed(compactLight) { Box(Modifier.fillMaxSize().padding(bottom = KEYBOARD)) { live.Screen() } } }
        waitForIdle()
        val editor = heightDp(EDITOR_LIST_TAG)
        assertTrue(editor >= FIVE_LINES, "the editor keeps five lines beside the folded panel: $editor dp")
        header().assert(says("Collapsed")).assert(hasText("Sealed values (1)"))
        onNodeWithText(BODY, substring = true).assertDoesNotExist()

        header().performClick()
        waitForIdle()
        header().assert(says("Expanded"))
        onNodeWithText(BODY, substring = true).assertExists()
        val panel = heightDp(APPLY_SEALED_TAG)
        assertTrue(panel <= (ScreenshotSize.COMPACT.height - KEYBOARD.value) / 3, "opened, a third at most: $panel dp")
    }

    @Test
    fun withoutTheKeyboardThePanelIsOpenAndTakesAtMostAThird() = uiTest(compactLight) {
        val live = ApplyFixtures.sealedRevealed()
        setContent { Themed(compactLight) { live.Screen() } }
        waitForIdle()
        header().assert(says("Expanded"))
        val panel = heightDp(APPLY_SEALED_TAG)
        val editor = heightDp(EDITOR_LIST_TAG)
        assertTrue(panel <= ScreenshotSize.COMPACT.height / 3f, "a third at most: $panel dp")
        assertTrue(editor >= FIVE_LINES, "the editor keeps five lines beside the open panel: $editor dp")
        onNodeWithTag(revealCopyTag(PASSWORD), useUnmergedTree = true).assertIsDisplayed()
        // Room for all of it: the reveal's bar with Hide all, the key's line and the value.
        onNodeWithTag(REVEAL_HIDE_TAG).assertIsDisplayed()
        assertKeyLineInView()
        header().performClick()
        waitForIdle()
        header().assert(says("Collapsed"))
    }

    @Test
    fun atTwiceTheFontSizeThePanelStartsFoldedAndAShownValueComesIntoView() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = PHONE_HEIGHT,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val live = ApplyFixtures.sealedRevealed()
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(compactLight) { live.Screen() }
            }
        }
        waitForIdle()
        val editor = heightDp(EDITOR_LIST_TAG)
        assertTrue(editor >= THREE_LINES_LARGE, "the editor keeps three lines at twice the font size: $editor dp")
        header().assert(says("Collapsed"))

        header().performClick()
        waitForIdle()
        header().assert(says("Expanded"))
        // Scrolled into view as it opens, with its name: no scroll by hand inside the panel.
        onNodeWithTag(revealValueTag(PASSWORD)).assertIsDisplayed()
        assertKeyLineInView()
        // Hide all stays reachable: above, in the panel's scroll.
        onNodeWithTag(REVEAL_HIDE_TAG).performScrollTo().assertIsDisplayed()
        val panel = heightDp(APPLY_SEALED_TAG)
        assertTrue(panel <= PHONE_HEIGHT / 4f, "a quarter at most at twice the font size: $panel dp")
    }

    /** The key's line of the shown value stands whole below the panel's header, not scrolled away above it. */
    private fun DesktopComposeUiTest.assertKeyLineInView() {
        val key = onNodeWithTag(applySealedKeyTag(PASSWORD)).fetchSemanticsNode().boundsInRoot
        val header = header().fetchSemanticsNode().boundsInRoot
        assertTrue(key.top >= header.bottom, "the key's line is in view: its top ${key.top}, the header's bottom ${header.bottom}")
    }

    private companion object {
        /** A phone's keyboard with its suggestion strip, in dp. */
        val KEYBOARD = 320.dp

        /** A phone's window at twice the font size, in dp: the walk's 412 by 915 less the status and navigation bars. */
        const val PHONE_HEIGHT = 860
        const val FIVE_LINES = 80f
        const val THREE_LINES_LARGE = 100f
        const val BODY = "Sealed when the text came in"
        val PASSWORD = ObjectPath.of("data", "password")
    }
}
