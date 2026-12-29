package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.feature.detail.edit.EDIT_TARGET_TAG
import io.github.johnnycube.pock8s.feature.detail.edit.EditCluster
import io.github.johnnycube.pock8s.feature.detail.edit.EditFixtures
import io.github.johnnycube.pock8s.feature.detail.manifest.APPLY_CURRENT_TAG
import io.github.johnnycube.pock8s.feature.detail.manifest.APPLY_TARGET_TAG
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyFixtures
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlToolbar
import io.github.johnnycube.pock8s.feature.detail.yaml.editorLineTag
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.SidewaysKeyboard
import io.github.johnnycube.pock8s.ui.testing.forEveryCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * YAML on a phone held sideways. Between the status bar and the dock such a phone leaves a screen about 270 dp (measured on an
 * emulator), and the rows above the text took them all: no line was in view until one scrolled.
 */
@OptIn(ExperimentalTestApi::class)
class LowWindowDetailTest {
    /**
     * On Android a text field that is asked how wide it would like to be is laid out for the answer and asks to be measured
     * again: the one-row toolbar did so without end, and the app stood still while the user typed.
     */
    @Test
    fun theToolbarDoesNotAskItsSearchHowWideItWouldBe() {
        var asked = 0
        val field = object : MeasurePolicy {
            override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult =
                layout(constraints.maxWidth, 48.dp.roundToPx()) {}

            override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
                0.also { asked++ }
        }
        ScreenshotMatrix.renderWindow(923, 411, content = {
            YamlToolbar(end = true, search = { Layout({}, Modifier.weight(1f).testTag("search"), field) }) { Text("Undo") }
        }) {
            val search = onNodeWithTag("search").getUnclippedBoundsInRoot()
            assertTrue(search.right - search.left > 600.dp, "$search takes what the button leaves")
            assertEquals(0, asked)
        }
    }

    private fun sideways(content: @Composable () -> Unit, block: DesktopComposeUiTest.() -> Unit) = ScreenshotMatrix.renderSideways(
        ScreenshotTheme.DARK,
        { Box(Modifier.fillMaxWidth().padding(top = STATUS_BAR).height(PANE)) { content() } },
        block,
    )

    private fun DesktopComposeUiTest.assertLines(list: String, least: Int) {
        val height = onNodeWithTag(list).fetchSemanticsNode().boundsInRoot.height / density.density
        assertTrue(height >= least * LINE, "$least lines of the text are in view: $height dp")
    }

    @Test
    fun theYamlTabShowsLinesBelowItsOneRow() = sideways({
        DetailFixtures.Screen(DetailFixtures.deploymentYaml(), ScreenshotSize.COMPACT)
    }) {
        assertLines(YAML_LIST_TAG, 5)
        onNodeWithTag(YAML_EDIT_TAG).assertIsDisplayed()
        onNodeWithTag(YAML_SEARCH_TAG).assertIsDisplayed()
        onNodeWithText("Copy").assertIsDisplayed()
    }

    /** The name, the tabs and the buttons left the text no room above the keyboard. */
    @Test
    fun aSearchInTheYamlShowsLinesAboveTheKeyboard() = forEveryCase(1f, 1.5f, 2f, name = { "font scale $it" }) { scale ->
        val phone = SidewaysKeyboard()
        phone.render(scale, { DetailFixtures.Screen(DetailFixtures.deploymentYaml(), ScreenshotSize.COMPACT, keyboard = it) }) {
            with(phone) {
                val search = onNodeWithTag(YAML_SEARCH_TAG)
                typesIn(search)
                search.assertIsFocused()
                search.performTextInput("image")
                waitForIdle()
                assertInSight("the search", search)
                assertInSight("the next match", onNodeWithContentDescription("Next match"))
                val text = onNodeWithTag(YAML_LIST_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(text.bottom - text.top >= 18.dp * scale && text.bottom <= SidewaysKeyboard.KEYBOARD, "the text: $text")
                closes()
                search.assertIsFocused()
                onNodeWithText("Copy").assertIsDisplayed()
            }
        }
    }

    /** The keyboard of the palette, or of the list's filter beside it, takes nothing away. */
    @Test
    fun aKeyboardForAnotherFieldLeavesTheNameTheTabsAndTheButtons() {
        // Edit YAML stands beside the search, and in a row of its own where the user may not.
        val states = mapOf(
            "editable" to DetailFixtures.deploymentYaml(),
            "not editable" to DetailFixtures.deploymentYamlAs(AccessRoles.namespaceViewer),
        )
        forEveryCase(*states.keys.toTypedArray()) { case ->
            val state = states.getValue(case)
            val phone = SidewaysKeyboard()
            phone.render(content = { DetailFixtures.Screen(state, ScreenshotSize.COMPACT, keyboard = it) }) {
                with(phone) {
                    onNodeWithText("Copy").requestFocus()
                    opens()
                    onNodeWithTag(YAML_SEARCH_TAG).assertIsNotFocused().assertExists()
                    onNodeWithText(state.ref.label).assertIsDisplayed()
                    onNodeWithText("Overview").assertIsDisplayed()
                    onNodeWithTag(YAML_EDIT_TAG).assertExists()
                    onNodeWithText("Copy").assertExists()
                }
            }
        }
    }

    @Test
    fun anApplyShowsLinesWithItsTargetInTheTitlesRow() {
        val live = ApplyFixtures.three()
        sideways({ live.Screen() }) {
            assertLines(EDITOR_LIST_TAG, 4)
            listOf(APPLY_TARGET_TAG, APPLY_CURRENT_TAG, EDITOR_SEARCH_TAG).forEach { onNodeWithTag(it).assertIsDisplayed() }
            onNodeWithText("Review").assertIsDisplayed()
        }
    }

    /** With a notice above the text, as for most objects of a real cluster. */
    @Test
    fun anEditShowsLinesWithItsTargetInTheTitlesRow() {
        val live = EditFixtures.Live(EditCluster().apply { labels = mapOf("kustomize.toolkit.fluxcd.io/name" to "apps") })
        sideways({ live.Screen() }) {
            assertLines(EDITOR_LIST_TAG, 2)
            onNodeWithTag(EDITOR_SEARCH_TAG).assertIsDisplayed()
            onNodeWithTag(EDIT_TARGET_TAG).assertIsDisplayed()
            onNodeWithText("Review changes").assertIsDisplayed()
        }
    }

    /** The title names the object, so the longest namespace beside it is shortened first. */
    @Test
    fun aLongNamespaceLeavesTheEditsTitleItsRoom() = listOf(1f, 2f).forEach { fontScale ->
        val live = EditFixtures.Live(EditCluster(namespace = "n".repeat(63)))
        ScreenshotMatrix.renderWindow(915, 322, fontScale = fontScale, content = { live.Screen() }) {
            val title = onNodeWithText("Edit deployment/web").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(title.right - title.left >= 400.dp, "at $fontScale the title has ${title.right - title.left}")
            val target = onNodeWithTag(EDIT_TARGET_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(target.left >= title.right && target.right <= 915.dp, "at $fontScale $target after $title")
            val namespace = onNodeWithText("n".repeat(63), useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(namespace.right - namespace.left >= 100.dp, "at $fontScale the namespace has ${namespace.right - namespace.left}")
        }
    }

    @Test
    fun whatIsTypedInAnApplyIsInViewAboveTheKeyboard() = ApplyFixtures.three().let { live -> typed { live.Screen(it) } }

    @Test
    fun whatIsTypedInAnEditIsInViewAboveTheKeyboard() = EditFixtures.Live().let { live -> typed { live.Screen(it) } }

    /** The dock hides under the keyboard, so the screen goes down to the window's edge and pads itself for the keyboard. */
    private fun typed(screen: @Composable (WindowInsets) -> Unit) {
        var covered by mutableStateOf(0.dp)
        val content = @Composable { Box(Modifier.padding(top = STATUS_BAR)) { screen(WindowInsets(bottom = covered)) } }
        ScreenshotMatrix.renderSideways(ScreenshotTheme.DARK, content) {
            // A short text is one open block from the start.
            onAllNodesWithTag(editorLineTag(0)).takeIf { it.fetchSemanticsNodes().isNotEmpty() }?.onFirst()?.performClick()
            covered = KEYBOARD
            waitForIdle()
            assertLines(EDITOR_LIST_TAG, 2)
        }
    }

    @Test
    fun yamlSideways() = ScreenshotMatrix.captureSideways("detail-yaml") {
        DetailFixtures.Screen(DetailFixtures.deploymentYaml(), ScreenshotSize.COMPACT)
    }

    @Test
    fun editSideways() {
        val live = EditFixtures.Live()
        ScreenshotMatrix.captureSideways("edit-text") { live.Screen() }
    }

    @Test
    fun applySideways() {
        val live = ApplyFixtures.three()
        ScreenshotMatrix.captureSideways("apply-objects") { live.Screen() }
    }

    private companion object {
        val STATUS_BAR = 52.dp
        val PANE = 270.dp
        val KEYBOARD = 251.dp
        const val LINE = 18f
    }
}
