package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.feature.detail.edit.EditCluster
import io.github.johnnycube.pock8s.feature.detail.edit.EditFixtures
import io.github.johnnycube.pock8s.feature.detail.edit.EditIntent
import io.github.johnnycube.pock8s.feature.detail.edit.EditStep
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyCluster
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyFixtures
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyIntent
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyStep
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.PaneTitles
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.announcements
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Edit YAML and Apply keep the text in view while the server checks it, and a letter typed then ends the check: the field
 * keeps the focus, the cursor and the text all along, with a screen reader and with a keyboard alone.
 */
@OptIn(ExperimentalTestApi::class)
class TypingWhileCheckingTest {
    private val answer = CompletableDeferred<Unit>()
    private val held: suspend (ActionRequest) -> Unit = { answer.await() }
    private val refusal = KubeFailure.Forbidden(AccessQuery("update", "apps", "deployments"), "shop", null)

    private fun DesktopComposeUiTest.show(reader: TestReader?, screen: @Composable () -> Unit) {
        reader?.attach(this)
        setContent {
            Themed(compactLight) {
                if (reader != null) {
                    reader.ProvideScreen(screen)
                } else {
                    CompositionLocalProvider(LocalPaneTitles provides remember { PaneTitles() }, content = screen)
                }
            }
        }
        readerSettles()
    }

    /** The user is in the field, by keys, with the cursor in the middle of the text. */
    private fun DesktopComposeUiTest.inTheField(editor: SectionYamlEditor, reader: TestReader?): TextFieldState {
        onNodeWithTag(EDITOR_SECTION_TAG).performClick()
        onNodeWithTag(EDITOR_SECTION_TAG).performKeyInput { pressKey(Key.DirectionLeft) }
        val field = editor.openField()!!
        val at = field.text.indexOf("replicas: ") + "replicas: ".length
        field.edit { selection = TextRange(at) }
        readerSettles()
        reader?.goTo(EDITOR_SECTION_TAG)
        return field
    }

    private fun DesktopComposeUiTest.assertInTheField(reader: TestReader?, whenever: String) {
        onNodeWithTag(EDITOR_SECTION_TAG).assertIsFocused()
        assertEquals(emptyList(), reader?.brought.orEmpty(), whenever)
        assertEquals(emptyList(), announcements(), whenever)
    }

    /** From the field through a check that is under way to a letter that ends it. */
    private fun DesktopComposeUiTest.typeWhileChecked(editor: SectionYamlEditor, reader: TestReader?, review: () -> Unit) {
        val field = inTheField(editor, reader)
        val text = field.text.toString()
        val at = field.selection.start
        review()
        readerSettles()
        assertInTheField(reader, "while it is checked")
        assertEquals(text to TextRange(at), field.text.toString() to field.selection, "the check changes nothing in the field")
        onNodeWithTag(EDITOR_SECTION_TAG).performTextInput("1")
        readerSettles()
        assertInTheField(reader, "after the letter")
        assertEquals(text.replaceRange(at, at, "1") to TextRange(at + 1), field.text.toString() to field.selection)
    }

    private fun bothWays(test: DesktopComposeUiTest.(TestReader?) -> Unit) =
        listOf(TestReader(), null).forEach { reader -> uiTest(compactLight) { test(reader) } }

    @Test
    fun anEditKeepsTheUserInItsField() = bothWays { reader ->
        val live = EditFixtures.Live()
        live.server.writes.onSend = held
        show(reader) { live.Screen() }
        live.type("replicas: 2", "replicas: 3")
        typeWhileChecked(live.editor, reader) {
            live.viewModel.onIntent(EditIntent.Review)
            assertEquals(EditStep.Checking, live.viewModel.state.value.step)
        }
        assertIs<EditStep.Editing>(live.viewModel.state.value.step)
    }

    @Test
    fun anApplyKeepsTheUserInItsField() = bothWays { reader ->
        val live = ApplyFixtures.start()
        live.server.writes.onSend = held
        show(reader) { live.Screen() }
        live.paste(ApplyCluster.TWO)
        repeat(5) { readerSettles() }
        typeWhileChecked(live.editor, reader) {
            live.viewModel.onIntent(ApplyIntent.Review)
            assertIs<ApplyStep.Checking>(live.viewModel.state.value.step)
        }
        assertEquals(ApplyStep.Objects, live.viewModel.state.value.step)
    }

    /** The step before the check was the window's question and not the text. */
    @Test
    fun aCheckAfterTheWindowsQuestionIsLeftByTypingToo() = bothWays { reader ->
        val rig = EditRig()
        val live = EditFixtures.Live(EditCluster(rig, rig.prod.profile.id))
        show(reader) { live.Screen() }
        live.type("replicas: 2", "replicas: 3")
        waitForIdle()
        live.viewModel.onIntent(EditIntent.Review)
        readerSettles()
        assertEquals(EditStep.NeedsWindow, live.viewModel.state.value.step)
        live.server.writes.onSend = held
        live.viewModel.onIntent(EditIntent.OpenWindow)
        readerSettles()
        assertEquals(EditStep.Checking, live.viewModel.state.value.step)
        typeWhileChecked(live.editor, reader, review = {})
        assertIs<EditStep.Editing>(live.viewModel.state.value.step)
    }

    /** As with "Preview again" over a review. */
    @Test
    fun aCheckAfterAReviewIsLeftByTypingToo() = bothWays { reader ->
        val live = ApplyFixtures.start()
        show(reader) { live.Screen() }
        live.paste(ApplyCluster.TWO)
        readerSettles()
        live.viewModel.onIntent(ApplyIntent.Review)
        readerSettles()
        assertIs<ApplyStep.Review>(live.viewModel.state.value.step)
        live.server.writes.onSend = held
        live.viewModel.onIntent(ApplyIntent.Review)
        repeat(5) { readerSettles() }
        assertIs<ApplyStep.Checking>(live.viewModel.state.value.step)
        typeWhileChecked(live.editor, reader, review = {})
        assertEquals(ApplyStep.Objects, live.viewModel.state.value.step)
    }

    /** The field had the focus all along, and on a phone the problems are folded while it has it. */
    @Test
    fun aRefusalIsReadFromItsTitleAlsoFromTheField() = uiTest(compactLight) {
        val reader = TestReader()
        val live = EditFixtures.Live()
        live.server.writes.onSend = held
        live.server.dryRunFailure = refusal
        show(reader) { live.Screen() }
        live.type("replicas: 2", "replicas: 3")
        inTheField(live.editor, reader)
        live.viewModel.onIntent(EditIntent.Review)
        readerSettles()
        answer.complete(Unit)
        readerSettles()
        assertEquals(setOf<String?>("The server refused the dry run"), reader.brought.toSet())
    }

    @Test
    fun problemsAreReadFromTheirTitleAlsoFromTheField() = uiTest(compactLight) {
        val reader = TestReader()
        val live = EditFixtures.Live()
        show(reader) { live.Screen() }
        live.type("replicas: 2", "replicas: [2")
        inTheField(live.editor, reader)
        live.viewModel.onIntent(EditIntent.Review)
        readerSettles()
        assertEquals(setOf<String?>("Problems"), reader.brought.toSet())
    }

    @Test
    fun anAppliesRefusalIsReadAlsoFromTheField() = uiTest(compactLight) {
        val reader = TestReader()
        val live = ApplyFixtures.start()
        live.server.writes.onSend = held
        live.server.dryRunFailure = refusal
        show(reader) { live.Screen() }
        live.paste(ApplyCluster.TWO)
        readerSettles()
        inTheField(live.editor, reader)
        live.viewModel.onIntent(ApplyIntent.Review)
        readerSettles()
        answer.complete(Unit)
        readerSettles()
        assertEquals(setOf<String?>("The server refused the dry run."), reader.brought.toSet())
    }

    /** By touch alone the focus goes to no title: the problems unfold, as the keyboard makes room for them. */
    @Test
    fun byTouchARefusalLeavesTheField() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        show(null) { live.Screen() }
        live.type("replicas: 2", "replicas: [2")
        onNodeWithTag(EDITOR_SECTION_TAG).performClick()
        readerSettles()
        live.viewModel.onIntent(EditIntent.Review)
        readerSettles()
        assertEquals(false, live.editor.editing)
    }
}
