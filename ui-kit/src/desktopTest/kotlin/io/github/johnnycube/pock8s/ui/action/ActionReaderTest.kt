package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.FocusAfterOverlay
import io.github.johnnycube.pock8s.ui.overlay.LocalFocusAfterOverlay
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/** Where a screen reader is through the steps of a write, and what it hears of the countdown. */
@OptIn(ExperimentalTestApi::class)
class ActionReaderTest {
    private var state by mutableStateOf(ActionFlowState())
    private var left by mutableStateOf(emptyList<LeftWrites>())
    private val reader = TestReader()
    private var canceled = 0

    private fun test(block: DesktopComposeUiTest.() -> Unit) = runDesktopComposeUiTest(width = 400, height = 900) {
        reader.attach(this)
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                val scope = rememberCoroutineScope()
                val after =
                    remember { FocusAfterOverlay(scope, reader.place, toTitle = { reader.goTo("the screen's title") }, toShell = {}) }
                CompositionLocalProvider(LocalFocusAfterOverlay provides after) {
                    reader.Provide {
                        Box {
                            TextButton({}, Modifier.testTag("opener")) { Text("Delete") }
                            ActionFlowHost(state, LayoutClass.COMPACT, onEvent = {
                                if (it ==
                                    ActionEvent.Cancel
                                ) {
                                    canceled++
                                }
                            }, keyboard = WindowInsets())
                            LeftWritesHost(left, onEvent = { left = emptyList() }, onOpen = null)
                        }
                    }
                }
            }
        }
        reader.goTo("opener")
        block()
    }

    private fun DesktopComposeUiTest.show(step: ActionStep?) {
        state = state.copy(step = step)
        readerSettles()
    }

    private fun DesktopComposeUiTest.said(): String? = onAllNodes(hasTestTag(ANNOUNCEMENT_TAG)).fetchSemanticsNodes()
        .singleOrNull()?.config?.get(SemanticsProperties.ContentDescription)?.single()

    /** Cordon and restart have one step: the reader must not start on the button that does it. */
    @Test
    fun aSheetOfOneStepStartsAtWhatItAsks() = test {
        show(CONFIRM)
        assertEquals(listOf("Delete pod"), reader.brought)
    }

    @Test
    fun theConfirmationAfterTheChoiceIsReadFromItsStart() = test {
        show(ActionStep.DeleteInput(POD))
        assertEquals("Delete", reader.on)
        reader.goTo(null)
        show(CONFIRM)
        assertEquals("Delete pod", reader.on)
    }

    /** The write window opened with the PIN: the notice went, and the confirmation is in its place. */
    @Test
    fun theConfirmationAfterThePinIsReadFromItsStart() = test {
        show(ActionStep.ReadOnly(POD, StandardAction.DELETE, TARGET))
        assertEquals("PRD is read-only", reader.on)
        reader.goTo(null)
        show(ActionStep.Working(POD, StandardAction.DELETE))
        assertEquals(null, reader.on, "between two steps it is left alone")
        show(CONFIRM)
        assertEquals("Delete pod", reader.on)
    }

    @Test
    fun aCountdownNamesItsObjectAndItsStopIsSaid() = test {
        show(CONFIRM)
        show(COUNTING)
        assertEquals("Deleting web-1. Goes out in 5 s.", said())
        assertEquals("Cancel", reader.on)
        onNodeWithText("Cancel").performClick()
        assertEquals(1, canceled)
        reader.goTo(null)
        show(null)
        assertEquals("opener", reader.on, "back where the delete was asked for")
        assertEquals("Delete of web-1 stopped. Nothing was deleted.", said())
    }

    /** A name with a character that turns the text around or shows nothing is said as it is drawn. */
    @Test
    fun aCountdownSaysHiddenCharactersAsCodePoints() = test {
        val ref = POD.copy(name = "web\u202Etxt.exe\u200B")
        val drawn = "web‹U+202E›txt.exe‹U+200B›"
        show(COUNTING.copy(ref = ref))
        assertEquals("Deleting $drawn. Goes out in 5 s.", said())
        onNodeWithText("Cancel").performClick()
        show(null)
        assertEquals("Delete of $drawn stopped. Nothing was deleted.", said())
    }

    /** The last moment had passed: the request is on its way, and nothing may say otherwise. */
    @Test
    fun aCancelThatCameTooLateSaysNothingOfAStop() = test {
        show(COUNTING)
        onNodeWithText("Cancel").performClick()
        state = ActionFlowState(sending = listOf(SendingAction(POD, StandardAction.DELETE, sent = true)))
        readerSettles()
        assertEquals(null, said()?.takeIf { "stopped" in it })
    }

    /** The bar of the shell goes with its last write, and with it everything that could say so. */
    @Test
    fun aStopBelowAnotherScreenIsSaidToo() = test {
        left = listOf(LeftWrites.Standard(1, ClusterId("prd"), ActionFlowState(COUNTING)))
        readerSettles()
        assertEquals("opener", reader.on, "it takes nobody away from another screen")
        onNodeWithText("Cancel").performClick()
        readerSettles()
        onNodeWithTag(ANNOUNCEMENT_TAG).assertExists()
        assertEquals("Delete of web-1 stopped. Nothing was deleted.", said())
    }

    private companion object {
        val POD = ObjectRef(GroupKind.POD, "shop", "web-1")
        val TARGET = WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "shop", "Pod", listOf("web-1"))
        val FACTS = ActionFacts(StandardAction.DELETE)
        val CONFIRM = ActionStep.Confirm(POD, StandardAction.DELETE, TARGET, FACTS, Friction.ConfirmSheet(holdToConfirm = true))
        val COUNTING = ActionStep.Counting(POD, StandardAction.DELETE, TARGET, FACTS, 5.seconds, 5.seconds)
    }
}
