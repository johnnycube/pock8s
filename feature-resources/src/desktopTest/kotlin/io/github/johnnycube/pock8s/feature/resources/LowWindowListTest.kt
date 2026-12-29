package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.SidewaysKeyboard
import io.github.johnnycube.pock8s.ui.testing.forEveryCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** On a phone held sideways the list's header takes half the height or more, so it scrolls away with the rows. */
@OptIn(ExperimentalTestApi::class)
class LowWindowListTest {
    /** The pane's height on such a phone: the window without the status bar and the dock. */
    private fun sideways(fontScale: Float, block: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.renderWindow(WIDTH, HEIGHT, fontScale = fontScale, content = {
            ListFixtures.Screen(ListFixtures.manyByName(), withPane = false)
        }, block = block)

    @Test
    fun theHeaderScrollsAwayAndComesBackAtTheTop() {
        for (fontScale in listOf(1f, 1.3f, 2f)) {
            sideways(fontScale) {
                onNodeWithTag(LIST_TAG).performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.9f - HEIGHT) }
                waitForIdle()
                onNodeWithTag(FILTER_FIELD_TAG).assertIsNotDisplayed()
                val list = onNodeWithTag(LIST_TAG).fetchSemanticsNode().size.height
                assertTrue(list > HEIGHT * 0.9f, "the rows have $list of $HEIGHT at $fontScale")

                repeat(4) { onNodeWithTag(LIST_TAG).performTouchInput { swipeDown() } }
                waitForIdle()
                onNodeWithTag(FILTER_FIELD_TAG).assertIsDisplayed()
                onNodeWithTag(APPLY_YAML_TAG).assertIsDisplayed()
            }
        }
    }

    /** A list whose header has left with a scroll of its rows, and then [change] of what it shows. */
    private fun scrolledAway(change: (ResourceListState) -> ResourceListState, check: DesktopComposeUiTest.() -> Unit) {
        var state by mutableStateOf(ListFixtures.manyByName())
        ScreenshotMatrix.renderWindow(WIDTH, HEIGHT, content = { ListFixtures.Screen(state, withPane = false) }) {
            onNodeWithTag(LIST_TAG).performTouchInput { swipeUp() }
            waitForIdle()
            onNodeWithTag(FILTER_FIELD_TAG).assertIsNotDisplayed()
            state = change(state)
            waitForIdle()
            check()
        }
    }

    @Test
    fun theHeaderComesBackForAnotherNamespace() = scrolledAway({ it.copy(scope = NamespaceScope.Named("kube-system")) }) {
        onNode(hasContentDescription("in kube-system", substring = true)).assertIsDisplayed()
    }

    @Test
    fun theBarOfAnUnreachableClusterIsSeenWhileTheHeaderIsAway() = scrolledAway({
        it.copy(phase = ListFixtures.unreachable(reconnecting = false).phase)
    }) { onNodeWithTag(RETRY_TAG).assertIsDisplayed() }

    @Test
    fun theNoteOfAKindThatIsNotWatchedIsSeenWhileTheHeaderIsAway() = scrolledAway({ it.copy(refreshEvery = 30.seconds) }) {
        onNodeWithTag(POLLED_NOTE_TAG).assertIsDisplayed()
    }

    @Test
    fun newRowsLeaveTheHeaderAway() = scrolledAway({ it.copy(rows = it.rows.drop(1)) }) {
        onNodeWithTag(FILTER_FIELD_TAG).assertIsNotDisplayed()
    }

    @Test
    fun aSortTheUserAskedForShowsTheHeader() {
        var state by mutableStateOf(ListFixtures.manyByName())
        ScreenshotMatrix.renderWindow(WIDTH, HEIGHT, content = {
            ListFixtures.Screen(state, withPane = false, onIntent = { if (it is ListIntent.SortBy) state = ListFixtures.manyByCpu() })
        }) {
            // Opened while the header stands, and chosen after a part of it has left.
            onNodeWithText("Sort: Name").performClick()
            onNodeWithTag(LIST_PANE_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, HEIGHT.toFloat()) }
            onNodeWithTag(FILTER_FIELD_TAG).assertIsNotDisplayed()
            onNode(hasText("CPU") and hasClickAction()).performClick()
            waitForIdle()
            onNodeWithTag(FILTER_FIELD_TAG).assertIsDisplayed()
        }
    }

    /** A screen reader scrolls by these: the range says that something is above, and the action brings it back. */
    @Test
    fun aScreenReaderCanBringTheHeaderBack() = scrolledAway({ it }) {
        val pane = onNodeWithTag(LIST_PANE_TAG)
        val range = pane.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(range.value() > 0f && range.value() == range.maxValue(), "${range.value()} of ${range.maxValue()}")
        pane.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -range.maxValue()) }
        waitForIdle()
        assertEquals(0f, range.value())
        onNodeWithTag(FILTER_FIELD_TAG).assertIsDisplayed()
        onNodeWithTag(APPLY_YAML_TAG).assertIsDisplayed()
    }

    /** The keyboard reaches a control of the header with Shift+Tab, and must not go on where nothing is seen. */
    @Test
    fun theHeaderComesBackWithTheKeyboardsFocus() = scrolledAway({ it }) {
        onNodeWithTag(APPLY_YAML_TAG).requestFocus()
        waitForIdle()
        onNodeWithTag(APPLY_YAML_TAG).assertIsFocused().assertIsDisplayed()
    }

    /** The title and the chips left the rows no room above the keyboard. */
    @Test
    fun theFilterAndARowAreInSightWhileTheUserTypes() = forEveryCase(1f, 1.5f, 2f, name = { "font scale $it" }) { scale ->
        val list = ListFixtures.manyByName()
        val phone = SidewaysKeyboard()
        phone.render(scale, { ListFixtures.Screen(list, withPane = false, keyboard = it) }) {
            with(phone) {
                val filter = onNodeWithTag(FILTER_FIELD_TAG)
                typesIn(filter)
                filter.assertIsFocused()
                val field = assertInSight("the filter", filter)
                val rows = onNodeWithTag(LIST_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(rows.top >= field.bottom && rows.bottom <= SidewaysKeyboard.KEYBOARD, "the rows: $rows")
                // 56 dp are left, a row at the normal size. One of large text has four lines, 112 dp at 1.5 and 149 at 2: its name
                // is seen whole.
                val first = list.rows.first()
                val row = rowTag(first.key)
                if (scale == 1f) assertInSight("the first row", onNodeWithTag(row))
                assertInSight("its name", onNode(hasText(first.ref.name) and hasAnyAncestor(hasTestTag(row)), useUnmergedTree = true))
                closes()
                filter.assertIsFocused()
                onNodeWithTag(APPLY_YAML_TAG).assertIsDisplayed()
            }
        }
    }

    /** The keyboard of the palette or of a picker takes nothing away. */
    @Test
    fun aKeyboardForAnotherFieldLeavesTheHeader() {
        val phone = SidewaysKeyboard()
        phone.render(content = { ListFixtures.Screen(ListFixtures.manyByName(), withPane = false, keyboard = it) }) {
            with(phone) {
                onNodeWithTag(APPLY_YAML_TAG).requestFocus()
                opens()
                onNodeWithTag(FILTER_FIELD_TAG).assertIsNotFocused().assertIsDisplayed()
                onNodeWithText("pods").assertIsDisplayed()
                onNodeWithTag(APPLY_YAML_TAG).assertIsDisplayed()
                onNode(hasText("Failing", substring = true) and hasClickAction()).assertIsDisplayed()
            }
        }
    }

    @Test
    fun inATallWindowTheHeaderStays() = ScreenshotMatrix.renderWindow(400, 860, content = {
        ListFixtures.Screen(ListFixtures.manyByName(), withPane = false)
    }) {
        onNodeWithTag(LIST_TAG).performTouchInput { swipeUp() }
        waitForIdle()
        onNodeWithTag(FILTER_FIELD_TAG).assertIsDisplayed()
    }

    private companion object {
        const val WIDTH = 915
        const val HEIGHT = 320
    }
}
