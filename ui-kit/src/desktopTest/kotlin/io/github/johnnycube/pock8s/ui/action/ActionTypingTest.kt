package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The sheets of an action while the user types into them and presses Back (emulator walk F1 and F2). */
@OptIn(ExperimentalTestApi::class)
class ActionTypingTest {
    private val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
    private val phone = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)

    @Test
    fun aCountAndLinesKeepEveryCharacterWhileTheFlowAnswersLate() {
        val labels = ActionStep.MetadataInput(web, StandardAction.EDIT_LABELS, text = "", current = emptyMap())
        listOf(ActionStep.ScaleInput(web, "", before = 2) to "1250", labels to "tier=front").forEach { (first, text) ->
            var step by mutableStateOf<ActionStep>(first)
            var heard by mutableStateOf(0)
            val typed = mutableListOf<Pair<String, Int>>()
            fun answer(change: Pair<String, Int>) {
                val late = change.first
                heard = change.second
                step = when (val now = step) {
                    is ActionStep.ScaleInput -> now.copy(count = late)
                    is ActionStep.MetadataInput -> now.copy(text = late)
                    else -> now
                }
            }
            ScreenshotMatrix.render(phone, content = {
                ActionFlowHost(ActionFlowState(step, typed = heard), LayoutClass.COMPACT, onEvent = { event ->
                    if (event is ActionEvent.CountChanged) typed += event.text to event.edit
                    if (event is ActionEvent.LinesChanged) typed += event.text to event.edit
                })
            }) {
                fun shown() = onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
                text.forEachIndexed { index, letter ->
                    onNode(hasSetTextAction()).performTextInput(letter.toString())
                    waitForIdle()
                    typed.getOrNull(index - 2)?.let(::answer)
                    waitForIdle()
                }
                assertEquals(text, shown())
                typed.toList().forEach {
                    answer(it)
                    waitForIdle()
                }
                assertEquals(text, shown())
            }
        }
    }

    @Test
    fun aCountTakesDigitsOnly() {
        val typed = mutableListOf<String>()
        ScreenshotMatrix.render(phone, content = {
            ActionFlowHost(ActionFlowState(ActionStep.ScaleInput(web, "2", before = 2)), LayoutClass.COMPACT, onEvent = { event ->
                if (event is ActionEvent.CountChanged) typed += event.text
            })
        }) {
            onNode(hasSetTextAction()).performTextClearance()
            onNode(hasSetTextAction()).performTextInput("a4-0")
            waitForIdle()
            assertEquals("40", onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            assertEquals("40", typed.last())
        }
    }

    @Test
    fun systemBackClosesTheStepsOfAnAction() {
        val back = BackTester()
        val sent = mutableListOf<Any>()
        ScreenshotMatrix.render(phone, content = {
            back.Provide {
                ActionFlowHost(ActionFlowState(ActionStep.ScaleInput(web, "2", before = 2)), LayoutClass.COMPACT, onEvent = { sent += it })
            }
        }) {
            assertTrue(back.press())
            assertEquals(ActionEvent.Cancel, sent.last())
        }
        ScreenshotMatrix.render(phone, content = {
            val state = PackActionState(step = PackSamples.suspendRunning())
            back.Provide { PackActionHost(state, LayoutClass.COMPACT, onEvent = { sent += it }) }
        }) {
            assertTrue(back.press())
            assertEquals(PackEvent.Cancel, sent.last())
        }
        ScreenshotMatrix.render(phone, content = {
            back.Provide { ActionFlowHost(ActionFlowState(), LayoutClass.COMPACT, onEvent = {}) }
        }) {
            assertFalse(back.press(), "nothing is open: Back is the screen's")
        }
    }
}
