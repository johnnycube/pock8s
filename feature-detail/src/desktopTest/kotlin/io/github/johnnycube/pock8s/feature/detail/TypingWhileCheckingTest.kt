package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextRange
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.feature.detail.edit.EditCluster
import io.github.johnnycube.pock8s.feature.detail.edit.EditFixtures
import io.github.johnnycube.pock8s.feature.detail.edit.EditIntent
import io.github.johnnycube.pock8s.feature.detail.edit.EditStep
import io.github.johnnycube.pock8s.feature.detail.manifest.APPLY_REVIEW_BUTTON_TAG
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyCluster
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyFixtures
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyIntent
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyStep
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.PaneTitles
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.announcements
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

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

    /**
     * Regression: the Review button went when the check began, and a screen reader that had pressed it fell into the text. It
     * is the same control all along, disabled while the server is asked.
     */
    private fun DesktopComposeUiTest.assertReviewStays(button: SemanticsMatcher, checking: () -> Boolean) {
        val before = onNode(button).fetchSemanticsNode().id
        onNode(button).performClick()
        readerSettles()
        assertTrue(checking())
        onNode(button).assertIsDisplayed().assertIsNotEnabled()
        assertEquals(before, onNode(button).fetchSemanticsNode().id)
    }

    @Test
    fun theReviewButtonOfAnEditStaysWhileTheServerIsAsked() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        live.server.writes.onSend = held
        show(null) { live.Screen() }
        live.type("replicas: 2", "replicas: 3")
        readerSettles()
        assertReviewStays(hasText("Review", substring = true) and hasClickAction()) {
            live.viewModel.state.value.step == EditStep.Checking
        }
    }

    @Test
    fun theReviewButtonOfAnApplyStaysWhileTheServerIsAsked() = uiTest(compactLight) { applyReviewStays() }

    /** A phone sideways, where the button stands beside the objects. */
    @Test
    fun theReviewButtonOfAnApplyStaysInALowWindow() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = 420,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) { applyReviewStays() }

    private fun DesktopComposeUiTest.applyReviewStays() {
        val live = ApplyFixtures.start()
        live.server.writes.onSend = held
        show(null) { live.Screen() }
        live.paste(ApplyCluster.TWO)
        repeat(5) { readerSettles() }
        assertReviewStays(hasTestTag(APPLY_REVIEW_BUTTON_TAG)) { live.viewModel.state.value.step is ApplyStep.Checking }
    }

    /** Regression: the Review button went and the problem stood above the text, and nobody who types heard of it. */
    @Test
    fun aManifestThatBecomesInvalidWhileTypingIsSaidOnce() = uiTest(compactLight) {
        val reader = TestReader()
        val live = ApplyFixtures.start()
        show(reader) { live.Screen() }
        live.paste(ApplyCluster.TWO)
        repeat(10) { readerSettles() }
        inTheField(live.editor, reader)
        assertEquals(emptyList(), announcements())

        val broken = mapOf(0 to listOf(ManifestProblem(ManifestProblem.Kind.DUPLICATE_KEY, line = 3, column = 1, path = "metadata")))
        fun type(problems: Map<Int, List<ManifestProblem>>) {
            live.server.problems = problems
            onNodeWithTag(EDITOR_SECTION_TAG).performTextInput("1")
            readerSettles()
        }
        repeat(2) { round ->
            type(broken)
            val said = announcements().single()
            assertTrue(said.startsWith("Problems. Line 3, column 1: "), said)
            assertTrue(".." !in said, said)
            repeat(10) { readerSettles() }
            type(broken)
            assertEquals(emptyList(), announcements(), "round $round: the text is still as wrong as before")
            type(emptyMap())
            assertEquals(emptyList(), announcements(), "round $round: Review is back")
        }
        assertEquals(emptyList(), reader.brought, "who types stays in the field")
    }

    /** Another object with problems was chosen: its row says so, and nothing about the text changed. */
    @Test
    fun choosingAnObjectWithProblemsAnnouncesNone() = uiTest(compactLight) {
        val live = ApplyFixtures.Live()
        live.server.problems = mapOf(1 to listOf(ManifestProblem(ManifestProblem.Kind.DUPLICATE_KEY, line = 14, column = 3)))
        show(TestReader()) { live.Screen() }
        live.paste(ApplyCluster.TWO)
        repeat(10) { readerSettles() }
        live.viewModel.onIntent(ApplyIntent.Select(1))
        readerSettles()
        assertEquals(emptyList(), announcements())
    }

    /** Regression: the selection fell back to the object that is left, which was taken for a choice, and nothing was said. */
    @Test
    fun aProblemIsSaidWhenTheTextLosesTheSelectedObjectToo() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        show(TestReader()) { live.Screen() }
        live.paste(ApplyCluster.TWO)
        repeat(10) { readerSettles() }
        live.viewModel.onIntent(ApplyIntent.Select(1))
        readerSettles()
        assertEquals(emptyList(), announcements())

        live.server.problems = mapOf(0 to listOf(ManifestProblem(ManifestProblem.Kind.DUPLICATE_KEY, line = 3, column = 1)))
        onNodeWithTag(EDITOR_SECTION_TAG).performTextReplacement(ApplyCluster.TWO.substringBefore("---"))
        readerSettles()
        assertEquals(1 to 0, live.viewModel.state.value.let { it.objects.size to it.selected })
        assertTrue(announcements().single().startsWith("Problems. Line 3, column 1: "))
    }

    /** "Start empty" is there to type into; and a tap anywhere below the text goes to its end. */
    @Test
    fun anEmptyDocumentTakesTheKeysAtOnceAndATapAnywhere() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        show(null) { live.Screen() }
        onNodeWithText("Start empty").performClick()
        readerSettles()
        onNodeWithTag(EDITOR_SECTION_TAG).assertIsFocused().performTextInput("kind: Pod")
        readerSettles()
        assertEquals("kind: Pod", live.editor.text.trimEnd())
        live.editor.openField()!!.edit { selection = TextRange(0) }
        // The focus leaves the field, as Back with the keyboard up does on a phone.
        onNodeWithText("Undo").requestFocus()
        readerSettles()
        onNodeWithTag(EDITOR_SECTION_TAG).assertIsNotFocused()
        onNodeWithTag(EDITOR_LIST_TAG).performTouchInput { click(Offset(centerX, bottom - 8f)) }
        readerSettles()
        onNodeWithTag(EDITOR_SECTION_TAG).assertIsFocused()
        assertEquals(TextRange("kind: Pod".length), live.editor.openField()!!.selection)
    }
}
