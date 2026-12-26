package io.github.johnnycube.pock8s.ui.empty

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class EmptyStateTest {
    private val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)

    /**
     * An empty state that answers what the user did is announced once it shows, politely, as one live region with its
     * heading; any other is not, so a list that empties by itself does not interrupt. The pane passes it on (it used to
     * take the parameter and drop it), as poctos's does.
     */
    @Test
    fun onlyAnAnnouncedEmptyStateIsALiveRegion() {
        listOf(true, false).forEach { announced ->
            ScreenshotMatrix.render(compact, content = { _ ->
                EmptyPane(Pock8sIcons.Kind, "Outcome unknown", "Look at the object before you try again.", announced = announced)
            }) {
                val text = onNodeWithTag(EmptyStateTags.TEXT).fetchSemanticsNode().config
                assertEquals(if (announced) LiveRegionMode.Polite else null, text.getOrNull(SemanticsProperties.LiveRegion))
                assertTrue(text.contains(SemanticsProperties.Heading))
            }
            ScreenshotMatrix.render(compact, content = { _ ->
                EmptyState(Pock8sIcons.Kind, "Outcome unknown", "Look at the object before you try again.", announced = announced)
            }) {
                val text = onNodeWithTag(EmptyStateTags.TEXT).fetchSemanticsNode().config
                assertEquals(if (announced) LiveRegionMode.Polite else null, text.getOrNull(SemanticsProperties.LiveRegion))
            }
        }
    }

    @Test
    fun theIconGrowsWithTheText() {
        fun height(fontScale: Float): Float {
            var found = 0f
            // Texts of one line at both sizes, so that what they add is known and the rest is the icon.
            ScreenshotMatrix.renderWindow(400, 860, fontScale = fontScale, content = { EmptyState(Pock8sIcons.Kind, "None", "Empty.") }) {
                val whole = onNodeWithTag(EmptyStateTags.TEXT).getUnclippedBoundsInRoot()
                val title = onNodeWithText("None", useUnmergedTree = true).getUnclippedBoundsInRoot()
                found = (title.top - whole.top).value
            }
            return found
        }
        // 40 dp of icon, and 12 dp below it.
        assertEquals(52f, height(1f), 0.5f)
        assertEquals(92f, height(2f), 0.5f)
    }

    /** TalkBack reads the title and the sentence as one heading; the icon says nothing, the action is a stop of its own. */
    @Test
    fun theTitleAndTheSentenceAreOneHeadingAndTheActionItsOwnStop() {
        var cleared = 0
        ScreenshotMatrix.render(compact, content = { _ ->
            EmptyPane(Pock8sIcons.Search, "No line matches", "Clear the filter to see every line.") {
                OutlinedButton(onClick = { cleared++ }) { Text("Clear the filter") }
            }
        }) {
            val text = onNodeWithTag(EmptyStateTags.TEXT).fetchSemanticsNode().config
            val texts = text.getOrNull(SemanticsProperties.Text)?.map { it.text }
            assertEquals(listOf("No line matches", "Clear the filter to see every line."), texts)
            assertTrue(text.contains(SemanticsProperties.Heading))
            // The icon is decoration. The sentence has no full stop of its own: the screen reader sets one before "Heading".
            assertEquals(
                listOf("No line matches", "Clear the filter to see every line"),
                text.getOrNull(SemanticsProperties.ContentDescription),
            )
            onNode(hasText("Clear the filter") and hasClickAction()).performClick()
            assertEquals(1, cleared)
        }
    }

    /** Centred in its pane, never wider than the sentence reads well, and whole at twice the font size on a phone. */
    @Test
    fun itIsCentredNarrowAndScrollsWhenItDoesNotFit() {
        val expanded = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.LIGHT)
        val pane: @Composable (ScreenshotVariant) -> Unit = { _ ->
            EmptyPane(Pock8sIcons.Kind, "No object open", "Tap the info icon at the end of a row.")
        }
        ScreenshotMatrix.render(expanded, content = pane) {
            val root = onRoot().getUnclippedBoundsInRoot()
            val text = onNodeWithTag(EmptyStateTags.TEXT).getUnclippedBoundsInRoot()
            assertTrue(text.right - text.left <= EmptyStateMaxWidth, "at most $EmptyStateMaxWidth wide")
            assertEquals((root.left + root.right) / 2, (text.left + text.right) / 2, absoluteDp = 1f)
            assertEquals((root.top + root.bottom) / 2, (text.top + text.bottom) / 2, absoluteDp = 40f)
        }
        runDesktopComposeUiTest(width = 320, height = 300, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    Themed(compact) {
                        EmptyPane(
                            Pock8sIcons.Kind,
                            "No pods match the filters",
                            "Hidden by the filters: 8 pods. Clear them to see the whole list.",
                        )
                    }
                }
            }
            // Taller than the window, so it starts at the top and scrolls rather than being cut above and below.
            assertTrue(onNodeWithTag(EmptyStateTags.TEXT).getUnclippedBoundsInRoot().top >= 0.dp)
        }
    }

    private fun assertEquals(expected: Dp, actual: Dp, absoluteDp: Float) =
        assertTrue((expected - actual).value in -absoluteDp..absoluteDp, "$actual is not within $absoluteDp of $expected")
}
