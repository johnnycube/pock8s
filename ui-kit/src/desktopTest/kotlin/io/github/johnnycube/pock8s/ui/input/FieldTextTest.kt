package io.github.johnnycube.pock8s.ui.input

import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals

/** A field over a model that answers when the test says so, may skip answers and changes the text by itself. */
@OptIn(ExperimentalTestApi::class)
class FieldTextTest {
    private class Model(private val clean: (String) -> String = { it }) {
        var shown by mutableStateOf(ModelText("", null, 0))
        private var now = shown
        private val waiting = ArrayDeque<Pair<String, Int>>()

        fun hear(text: String, edit: Int) = waiting.addLast(text to edit)

        /** Works off [changes] of what is waiting and shows the last answer only: a flow passes the others over. */
        fun answer(changes: Int = waiting.size) {
            repeat(changes) {
                val (text, edit) = waiting.removeFirst()
                now = ModelText(clean(text), null, maxOf(now.typed, edit))
            }
            shown = now
        }

        /** What the model does on its own. */
        fun own(text: String) {
            now = now.copy(text = text)
            shown = now
        }
    }

    private fun fieldTest(
        model: () -> Model,
        clean: (String) -> String = { it },
        block: DesktopComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
        val current = model()
        val field = rememberFieldText(current.shown.text, current.shown.typed, clean, current::hear)
        TextField(field.value, field::change)
    }, block = block)

    private fun DesktopComposeUiTest.field() = onNode(hasSetTextAction())

    private fun DesktopComposeUiTest.assertShown(text: String, message: String? = null) {
        waitForIdle()
        assertEquals(text, field().fetchSemanticsNode().config[SemanticsProperties.EditableText].text, message)
    }

    private fun DesktopComposeUiTest.type(text: String) = text.forEach {
        field().performTextInput(it.toString())
        waitForIdle()
    }

    @Test
    fun answersThatComeLateOrTogetherChangeNothing() {
        val model = Model()
        fieldTest({ model }) {
            type("deploy")
            model.answer(1)
            assertShown("deploy")
            model.answer(3)
            assertShown("deploy")
            type(" shop")
            model.answer()
            assertShown("deploy shop")
        }
    }

    @Test
    fun aClearRightAfterAnswersThatCameTogetherEmptiesTheField() {
        val model = Model()
        fieldTest({ model }) {
            type("a")
            field().performTextClearance()
            type("a")
            // The first "a" and the empty text are passed over; the clear must not be taken for the answer to the latter.
            model.answer()
            assertShown("a")
            model.own("")
            assertShown("")
        }
    }

    @Test
    fun aCompletionToATextThatWasTypedBeforeIsTaken() {
        val model = Model()
        fieldTest({ model }) {
            type("pods")
            field().performTextReplacement("po")
            model.answer()
            assertShown("po")
            model.own("pods")
            assertShown("pods")
        }
    }

    @Test
    fun aResetToTheTextTheModelHadIsTaken() {
        val model = Model()
        model.own("web")
        fieldTest({ model }) {
            field().performTextReplacement("api")
            assertShown("api")
            // Heard and put back in one go: the model's text never changed.
            model.answer(0)
            model.shown = ModelText("web", null, Int.MAX_VALUE)
            assertShown("web")
        }
    }

    @Test
    fun whatTheModelMakesOfATextReachesTheField() {
        val model = Model { it.uppercase().take(4) }
        fieldTest({ model }) {
            type("lab")
            model.answer()
            assertShown("LAB")
            type("xy")
            model.answer(1)
            assertShown("LABxy", "the last letter is not heard yet")
            model.answer()
            assertShown("LABX")
        }
    }

    @Test
    fun aFieldWithTheModelsRuleNeverShowsWhatTheModelDrops() {
        val rule = { text: String -> text.uppercase().take(4) }
        val model = Model(rule)
        fieldTest({ model }, rule) {
            type("labxy")
            assertShown("LABX")
            model.answer()
            assertShown("LABX")
        }
    }

    @Test
    fun theTextOfAnotherModelIsTakenAlthoughItHasHeardNothing() {
        val first = Model()
        val second = Model().apply { own("other") }
        var current by mutableStateOf(first)
        fieldTest({ current }) {
            type("one")
            first.answer()
            assertShown("one")
            current = second
            assertShown("other")
            field().performTextReplacement("others")
            assertShown("others")
            second.answer()
            assertShown("others")
        }
    }
}
