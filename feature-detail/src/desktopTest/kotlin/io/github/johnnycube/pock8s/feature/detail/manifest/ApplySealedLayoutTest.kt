package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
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
import kotlin.test.assertEquals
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

    /** The software keyboard as the window reports it: its insets from the bottom, and the controller that hides it. */
    private class Keyboard(open: Boolean) : SoftwareKeyboardController {
        var height: Dp by mutableStateOf(if (open) KEYBOARD else 0.dp)

        override fun show() {
            height = KEYBOARD
        }

        override fun hide() {
            height = 0.dp
        }
    }

    /**
     * Third device walk, S9, a phone 1080 by 2424 at 420 dpi: the screen sits above the shell's dock, and the keyboard,
     * measured from the window's bottom, covers the dock first. The screen padded itself by the whole keyboard and left
     * about 400 px blank between Review and the keyboard; folded, the panel left the editor about three lines, and
     * opened it left none. Now the screen ends at the keyboard, and while the keyboard is open the panel yields to the
     * editor: it stays folded to its header, whose tap closes the keyboard and opens the panel.
     */
    @Test
    fun withTheKeyboardOpenTheScreenEndsAtTheKeyboardAndThePanelYieldsToTheEditor() = uiTest(compactLight) {
        val live = ApplyFixtures.sealedRevealed().apply { viewModel.onIntent(ApplyIntent.DismissClearClipboard) }
        val keyboard = Keyboard(open = true)
        setContent {
            Themed(compactLight) {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) { live.Screen(WindowInsets(bottom = keyboard.height)) }
                        Box(Modifier.fillMaxWidth().height(DOCK))
                    }
                }
            }
        }
        waitForIdle()
        val keyboardTop = ScreenshotSize.COMPACT.height - KEYBOARD.value
        val review = onNodeWithText("Review").fetchSemanticsNode().boundsInRoot
        assertTrue(review.bottom / density.density <= keyboardTop, "Review above the keyboard: ${review.bottom / density.density}")
        assertTrue(
            review.bottom / density.density >= keyboardTop - BAND,
            "no blank band above the keyboard: ${review.bottom / density.density}",
        )
        // Review of S9, F4: folded, the header still says a value is shown while the grant runs, and Hide all stays in it.
        header().assert(says(COLLAPSED_ONE_SHOWN))
        // Folded, Hide all is the lock icon: its name is all a screen reader has of it.
        onNodeWithTag(REVEAL_HIDE_TAG).assertIsDisplayed().assert(hasContentDescription("Hide all values"))
        onNodeWithTag(APPLY_TARGET_TAG).assertDoesNotExist()
        onNodeWithTag(APPLY_CURRENT_TAG).assertDoesNotExist()
        val editor = heightDp(EDITOR_LIST_TAG)
        assertTrue(editor >= SEVEN_LINES, "the editor keeps seven lines beside the folded panel: $editor dp")

        header().performClick()
        waitForIdle()
        assertEquals(0.dp, keyboard.height, "the header's tap closed the keyboard")
        onNodeWithTag(APPLY_TARGET_TAG).assertIsDisplayed()
        header().assert(says("Expanded"))
        onNodeWithTag(revealValueTag(PASSWORD)).assertIsDisplayed()
        onNodeWithTag(REVEAL_HIDE_TAG).assertIsDisplayed()

        keyboard.show()
        waitForIdle()
        header().assert(says(COLLAPSED_ONE_SHOWN))
        assertTrue(heightDp(EDITOR_LIST_TAG) >= SEVEN_LINES, "the keyboard back, the panel yields again")

        onNodeWithTag(REVEAL_HIDE_TAG).performClick()
        waitForIdle()
        header().assert(says("Collapsed"))
        onNodeWithTag(REVEAL_HIDE_TAG).assertDoesNotExist()
    }

    /** S9 did not reach it: the keyboard open at twice the font size. The target and the object's line fold away too. */
    @Test
    fun withTheKeyboardOpenAtTwiceTheFontSizeTheEditorKeepsLines() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = PHONE_HEIGHT,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val live = ApplyFixtures.sealedRevealed().apply { viewModel.onIntent(ApplyIntent.DismissClearClipboard) }
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(compactLight) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) { live.Screen(WindowInsets(bottom = KEYBOARD)) }
                        Box(Modifier.fillMaxWidth().height(DOCK))
                    }
                }
            }
        }
        waitForIdle()
        header().assert(says(COLLAPSED_ONE_SHOWN))
        val editor = heightDp(EDITOR_LIST_TAG)
        // Its own search and buttons take three lines on 320 dp; beside them its label and a line of text stay.
        assertTrue(editor >= LABEL_AND_LINE_LARGE, "the editor keeps its label and a line at twice the font size: $editor dp")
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
        header().assert(says(COLLAPSED_ONE_SHOWN))
    }

    @Test
    fun atTwiceTheFontSizeThePanelStartsFoldedAndAShownValueComesIntoView() = largeFont(ScreenshotMatrix.LARGE_FONT_WIDTH)

    /** S9's phone, 1080 by 2424 at 420 dpi: 412 dp wide, 780 dp between the status bar and the dock. */
    @Test
    fun onTheWalksPhoneAtTwiceTheFontSizeTheValueIsWholeAndHideAllInTheHeader() = largeFont(width = 412, height = 780)

    private fun largeFont(width: Int, height: Int = PHONE_HEIGHT) = runDesktopComposeUiTest(
        width = width,
        height = height,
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
        header().assert(says(COLLAPSED_ONE_SHOWN))

        header().performClick()
        waitForIdle()
        header().assert(says("Expanded"))
        // Scrolled into view as it opens, with its name, the value whole (S9: cut to 13 px until a swipe): no scroll by
        // hand inside the panel.
        assertKeyLineInView()
        val panelBounds = onNodeWithTag(APPLY_SEALED_TAG).fetchSemanticsNode().boundsInRoot
        val value = onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Password) and hasAnyAncestor(hasTestTag(APPLY_SEALED_TAG)),
            useUnmergedTree = true,
        ).fetchSemanticsNode().unclipped()
        val headerBounds = header().fetchSemanticsNode().boundsInRoot
        val editorNow = heightDp(EDITOR_LIST_TAG)
        assertTrue(
            value.bottom <= panelBounds.bottom,
            "the value whole in view: ${value.bottom} in $panelBounds, header $headerBounds, value $value, editor $editorNow dp",
        )
        // Hide all in the panel's header, above its scroll: no swipe (S9: five swipes at twice the font size).
        val hide = onNodeWithTag(REVEAL_HIDE_TAG).assertIsDisplayed().fetchSemanticsNode().unclipped()
        val key = onNodeWithTag(applySealedKeyTag(PASSWORD)).fetchSemanticsNode().unclipped()
        assertTrue(hide.bottom <= key.top, "Hide all above the scroll: ${hide.bottom}, the key's line at ${key.top}")
        val panel = heightDp(APPLY_SEALED_TAG)
        assertTrue(panel <= height / 3f, "a third at most at twice the font size with a value shown: $panel dp")
        val editor2 = heightDp(EDITOR_LIST_TAG)
        assertTrue(editor2 >= ONE_LINE_LARGE, "the editor keeps a line beside the value: $editor2 dp")
    }

    /** Where a node is drawn, also the part its scroll cuts off: `boundsInRoot` is clipped by every parent. */
    private fun SemanticsNode.unclipped(): Rect = Rect(positionInRoot, size.toSize())

    /** The key's line of the shown value stands whole below the panel's header, not scrolled away above it. */
    private fun DesktopComposeUiTest.assertKeyLineInView() {
        val key = onNodeWithTag(applySealedKeyTag(PASSWORD)).fetchSemanticsNode().unclipped()
        val header = header().fetchSemanticsNode().boundsInRoot
        assertTrue(key.top >= header.bottom, "the key's line is in view: its top ${key.top}, the header's bottom ${header.bottom}")
    }

    private companion object {
        /** A phone's keyboard with its suggestion strip, in dp. */
        val KEYBOARD = 320.dp

        /** The shell's dock below the screen, with the navigation bar: the device walk's 240 px at 420 dpi. */
        val DOCK = 92.dp

        /** What may stand between Review and the keyboard: its own padding, not the dock's height. */
        const val BAND = 24f
        const val SEVEN_LINES = 120f
        const val ONE_LINE_LARGE = 30f

        /** The folded header's state while one value is shown. */
        const val COLLAPSED_ONE_SHOWN = "Collapsed, 1 shown"
        const val LABEL_AND_LINE_LARGE = 64f

        /** A phone's window at twice the font size, in dp: the walk's 412 by 915 less the status and navigation bars. */
        const val PHONE_HEIGHT = 860
        const val FIVE_LINES = 80f
        const val THREE_LINES_LARGE = 100f
        const val BODY = "Sealed when the text came in"
        val PASSWORD = ObjectPath.of("data", "password")
    }
}
