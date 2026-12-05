package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** End to end on the JVM: fake port, real use cases, real ViewModel on real dispatchers, real screen. */
@OptIn(ExperimentalTestApi::class)
class ListAcceptanceTest {
    private val harness = ListHarness()

    /** Acceptance test of M3-4: the list reflects a change on the cluster within one second of the port emitting it. */
    @Test
    fun listReflectsAChangeOnTheClusterWithinOneSecond() = runDesktopComposeUiTest(WindowSize.COMPACT.width, WindowSize.COMPACT.height) {
        val table = harness.table(GroupKind.POD)
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
        val viewModel = harness.viewModel(
            computation = Dispatchers.Default,
            viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        setContent { TestTheme(dark = false) { ResourceListRoute(viewModel) } }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("api-1", substring = true)).fetchSemanticsNodes().isNotEmpty() }

        val emitted = TimeSource.Monotonic.markNow()
        table.value = ListState.Ready(
            Fixtures.podTable(Fixtures.podRow("api-1", state = HealthState.FAILED, reason = "CrashLoopBackOff"), Fixtures.podRow("api-2")),
        )
        waitUntil(timeoutMillis = 1_000) {
            onAllNodes(hasText("api-2", substring = true)).fetchSemanticsNodes().isNotEmpty() &&
                onAllNodes(hasText("CrashLoopBackOff", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }

        assertTrue(emitted.elapsedNow() < 1.seconds, "shown after ${emitted.elapsedNow()}")
        viewModel.viewModelScope.cancel()
    }

    /**
     * Rotation, resizing and split screen recreate the composition while the ViewModel stays: scroll position, the
     * pane selection and the filter must come back (CONTRIBUTING.md, testing rules).
     */
    @Test
    fun scrollSelectionAndFilterSurviveRecreation() = runDesktopComposeUiTest(WindowSize.MEDIUM.width, WindowSize.MEDIUM.height) {
        harness.table(GroupKind.POD).value = ListState.Ready(ListHarness.manyPods(500))
        val viewModel = harness.viewModel(
            computation = Dispatchers.Default,
            viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        val restoration = SaveRestoreTester(this)
        restoration.setContent { TestTheme(dark = false) { ResourceListRoute(viewModel, detailPane = ListFixtures.stubDetail) } }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("api-00000", substring = true)).fetchSemanticsNodes().isNotEmpty() }

        onNodeWithTag(FILTER_FIELD_TAG).performTextInput("api-001")
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("100 of 500 shown", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag(LIST_TAG).performScrollToIndex(60)
        val selectedKey = viewModel.state.value.rows[62].key
        onNodeWithTag(rowTag(selectedKey)).performTouchInput { click(Offset(width - 24f, centerY)) }
        onNodeWithText("pod/api-00162").assertIsDisplayed()

        restoration.emulateSaveAndRestore()

        onNodeWithTag(rowTag(selectedKey)).assertIsDisplayed()
        assertTrue(onAllNodes(hasText("api-00100", substring = true)).fetchSemanticsNodes().isEmpty(), "the list is still scrolled")
        onNodeWithText("pod/api-00162").assertIsDisplayed()
        onNodeWithTag(FILTER_FIELD_TAG).assertTextContains("api-001")
        viewModel.viewModelScope.cancel()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertTextContains(text: String) {
        val value = fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.EditableText)
        assertTrue(value?.text?.contains(text) == true, "field shows '${value?.text}'")
    }
}
