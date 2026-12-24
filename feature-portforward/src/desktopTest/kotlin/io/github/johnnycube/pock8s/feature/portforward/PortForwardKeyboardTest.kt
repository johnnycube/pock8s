package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.ui.guard.TYPED_CONFIRMATION_TAG
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** Emulator walk F11: the start screen did not make room for the keyboard at all. */
@OptIn(ExperimentalTestApi::class)
class PortForwardKeyboardTest {
    /** The screen above a dock of 92 dp, with a keyboard of [covered] dp over a phone of [height] dp. */
    private fun aboveTheDock(
        height: Int,
        covered: Int,
        content: @Composable (WindowInsets) -> Unit,
        block: DesktopComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), height = height, content = {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { content(WindowInsets(bottom = covered.dp)) }
            Box(Modifier.fillMaxWidth().height(92.dp))
        }
    }, block = block)

    private val pod = ObjectRef(GroupKind.POD, "shop", "api-1")

    @Test
    fun theConfirmationsButtonsStayAboveTheKeyboard() {
        val friction = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.PORT, "8080", false)
        val target = WriteTarget("PRD", "prod-eu", Environment.PRODUCTION, "shop", "Pod", listOf(pod.name))
        val forward = PortForwardTarget(pod, 8080)
        val state = PortForwardScreenState(
            ref = pod,
            choices = ChoicesState.Ready(pod, null, emptyList()),
            step = StartStep.Confirm(target, friction, forward),
        )
        listOf(860 to 400, 640 to 300).forEach { (height, covered) ->
            aboveTheDock(height, covered, { PortForwardScreen(state, onIntent = {}, keyboard = it) }) {
                onNodeWithTag(TYPED_CONFIRMATION_TAG).requestFocus()
                waitForIdle()
                val bottom = onNodeWithText("Cancel").assertIsDisplayed().getUnclippedBoundsInRoot().bottom
                assertTrue(bottom <= (height - covered).dp, "$height: Cancel ends at $bottom")
            }
        }
    }

    /** The ViewModel takes digits, five of them. The field showed "8080." while 8080 was what it forwarded to. */
    @Test
    fun aPortFieldNeverShowsWhatTheForwardDoesNotTake() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val harness = PortForwardHarness(TimeSource.Monotonic, scope.coroutineContext)
        val viewModel = PortForwardViewModel(harness.route(), harness.useCases, harness.navigator, SavedStateHandle(), scope)
        viewModel.onIntent(PortForwardIntent.SelectPort(null))
        val waiting = ArrayDeque<PortForwardIntent>()
        try {
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), height = 1600, content = {
                val state by viewModel.state.collectAsState()
                PortForwardScreen(state, onIntent = { waiting += it })
            }) {
                listOf(CUSTOM_PORT_TAG, LOCAL_PORT_TAG).forEach { tag ->
                    fun shown() = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
                    onNodeWithTag(tag).performTextClearance()
                    listOf("8080." to "8080", "812345" to "80808").forEach { (typed, expected) ->
                        typed.forEach { onNodeWithTag(tag).performTextInput(it.toString()) }
                        waitForIdle()
                        assertEquals(expected, shown())
                        while (waiting.isNotEmpty()) {
                            viewModel.onIntent(waiting.removeFirst())
                            waitForIdle()
                            assertEquals(expected, shown())
                        }
                    }
                }
                assertEquals("80808", viewModel.state.value.customPort)
                assertEquals("80808", viewModel.state.value.localPort)
            }
        } finally {
            scope.cancel()
        }
    }
}
