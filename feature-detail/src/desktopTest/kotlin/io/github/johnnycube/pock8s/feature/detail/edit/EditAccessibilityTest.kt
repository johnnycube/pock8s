package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.expandedDark
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_OPEN_LABEL_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_TOO_LONG_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionHighlight
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.feature.detail.yaml.editorLineTag
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The edit screen without touch and with a screen reader, and the editor's fields inside the keyboard privacy the app
 * provides.
 */
@OptIn(ExperimentalTestApi::class)
class EditAccessibilityTest {
    private fun DesktopComposeUiTest.fieldText(): String =
        onNodeWithTag(EDITOR_SECTION_TAG).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun clickLabel(label: String) =
        SemanticsMatcher("click label $label") { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }

    /** Removing `PrivateKeyboard` from the open block or the search fails here, as swapping the app's provider fails the app's test. */
    @Test
    fun theOpenBlockAndTheSearchSitInsideTheKeyboardPrivacy() = uiTest(compactLight) {
        val privacy = MarkingKeyboardPrivacy()
        val editor = SectionYamlEditor(YamlSamples.large(400), onChange = {})
        setContent { Themed(compactLight) { privacy.Provide { editor.Content(Modifier.fillMaxSize()) } } }
        onNodeWithTag(editorLineTag(3)).performClick()
        val private = hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG))
        onNode(hasTestTag(EDITOR_SECTION_TAG) and private).assertExists()
        onNode(hasTestTag(EDITOR_SEARCH_TAG) and private).assertExists()
        assertEquals(2, privacy.wrapped)
    }

    /** A bidi override and a zero-width space show as stand-ins in the open block, and the text keeps its bytes. */
    @Test
    fun hiddenCharactersShowAsStandInsInTheOpenBlock() = uiTest(compactLight) {
        val raw = "a: x‮y​z\nb: 󠀁t\n"
        val editor = SectionYamlEditor(raw, onChange = {})
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val stand = SectionHighlight.STAND_IN
        assertEquals("a: x${stand}y${stand}z\nb: $stand${stand}t", fieldText())
        assertEquals(raw, editor.text)
    }

    /**
     * An emoji's one presentation selector is drawn as it is, so a heart keeps its look; a selector after a letter, two in
     * a row and the supplement's still show as stand-ins, one per char.
     */
    @Test
    fun anEmojisPresentationSelectorIsNoStandIn() = uiTest(compactLight) {
        val raw = "a: \u2764\uFE0F 1\uFE0F\u20E3\nb: x\uFE0F \u2764\uFE0F\uFE0F \u2764\uDB40\uDD00\n"
        val editor = SectionYamlEditor(raw, onChange = {})
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val stand = SectionHighlight.STAND_IN
        assertEquals("a: \u2764\uFE0F 1\uFE0F\u20E3\nb: x$stand \u2764$stand$stand \u2764$stand$stand", fieldText())
        assertEquals(raw, editor.text)
    }

    /** Each line names the block it opens; the open block says which lines it holds, and its gutter stays silent. */
    @Test
    fun eachLineNamesTheBlockItOpens() = uiTest(compactLight) {
        val editor = SectionYamlEditor(YamlSamples.large(2_000), onChange = {})
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val row = onNodeWithTag(editorLineTag(3)).fetchSemanticsNode()
        assertEquals(Role.Button, row.config[SemanticsProperties.Role])
        val label = assertNotNull(row.config[SemanticsActions.OnClick].label)
        val (first, last) = assertNotNull(Regex("Edit lines (\\d+) to (\\d+)").matchEntire(label)).destructured
        onNodeWithTag(editorLineTag(3)).performClick()
        val open = onNodeWithTag(EDITOR_OPEN_LABEL_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf("Editing lines $first–$last"), open)
        val description = onNodeWithTag(EDITOR_SECTION_TAG).fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        assertEquals(listOf("YAML lines $first to $last, editable"), description)
        val numbers = SemanticsMatcher("a gutter of numbers") { node ->
            val texts = node.config.getOrNull(SemanticsProperties.Text).orEmpty()
            texts.any { text -> '\n' in text && text.all { it.isDigit() || it.isWhitespace() } }
        }
        assertEquals(0, onAllNodes(numbers).fetchSemanticsNodes().size)
    }

    /** Ctrl+Z, Ctrl+Shift+Z, Ctrl+F and Esc on a hardware keyboard. */
    @Test
    fun theEditorKeysUndoRedoSearchAndClose() = uiTest(expandedDark) {
        val editor = SectionYamlEditor(YamlSamples.large(2_000), onChange = {})
        setContent { Themed(expandedDark) { editor.Content(Modifier.fillMaxSize()) } }
        onNodeWithTag(editorLineTag(3)).performClick()
        val field = onNodeWithTag(EDITOR_SECTION_TAG)
        field.assertIsFocused()
        val before = editor.text
        field.performTextInput("x")
        assertNotEquals(before, editor.text)
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        assertEquals(before, editor.text, "undone")
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.Z) } } }
        assertNotEquals(before, editor.text, "redone")
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.F) } }
        onNodeWithTag(EDITOR_SEARCH_TAG).assertIsFocused()
        onNodeWithTag(EDITOR_SEARCH_TAG).performKeyInput { pressKey(Key.Escape) }
        assertNull(editor.openText(), "Esc closes the block")
    }

    /**
     * Ctrl+Enter or Cmd+Enter in the editor runs Review, as the button does, and types nothing; Enter alone stays a new
     * line. While the draft is checked the button is disabled, and the key neither sends nor types.
     */
    @Test
    fun ctrlEnterFromTheEditorOpensReview() = uiTest(expandedDark) {
        val live = EditFixtures.Live()
        val intents = mutableListOf<EditIntent>()
        var checking by mutableStateOf(false)
        setContent {
            Themed(expandedDark) {
                val state by live.viewModel.state.collectAsState()
                val shown = if (checking) state.copy(step = EditStep.Checking) else state
                EditScreen(
                    shown,
                    live.viewModel.editor,
                    onIntent = { intent ->
                        intents += intent
                        live.viewModel.onIntent(intent)
                    },
                )
            }
        }
        live.type("replicas: 2", "replicas: 3")
        val field = onNodeWithTag(EDITOR_SECTION_TAG)

        checking = true
        waitForIdle()
        field.performClick()
        field.assertIsFocused()
        val checked = live.editor.text
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        assertEquals(emptyList(), intents, "no Review while the draft is checked")
        assertEquals(checked, live.editor.text, "and no line break in the draft that is checked")
        checking = false
        waitForIdle()

        field.performClick()
        field.assertIsFocused()
        val before = live.editor.text
        field.performKeyInput { pressKey(Key.Enter) }
        assertEquals(emptyList(), intents, "Enter alone is a new line")
        val typed = live.editor.text
        assertEquals(before.count { it == '\n' } + 1, typed.count { it == '\n' }, "the control: Enter reaches the field")
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        assertEquals(listOf<EditIntent>(EditIntent.Review), intents)
        assertTrue(live.viewModel.state.value.step is EditStep.Review)
        assertEquals(typed, live.editor.text, "the key typed nothing into the draft")

        live.viewModel.onIntent(EditIntent.BackToEditor)
        waitForIdle()
        field.performClick()
        field.assertIsFocused()
        field.performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.Enter) } }
        assertEquals(listOf<EditIntent>(EditIntent.Review, EditIntent.Review), intents, "Cmd works for Ctrl")
        assertEquals(typed, live.editor.text)
    }

    /** A line too long for a block says so at itself, with the limit and what to do. */
    @Test
    fun aLineTooLongToEditSaysSoAtItself() = uiTest(compactLight) {
        val text = "a: 1\nlong: ${"x".repeat(13_000)}\n" + (0 until 200).joinToString("") { "k$it: v\n" }
        val editor = SectionYamlEditor(text, onChange = {})
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        // The long line wraps far below the window: its action, as TalkBack or a key would run it.
        onNodeWithTag(editorLineTag(1)).performSemanticsAction(SemanticsActions.OnClick)
        val notice = onNodeWithTag(EDITOR_TOO_LONG_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertTrue(notice.startsWith("Line 2 is longer than one block may be (12 KiB)"), notice)
        assertTrue("kubectl edit" in notice, notice)
        assertTrue(
            onNodeWithTag(EDITOR_TOO_LONG_TAG).fetchSemanticsNode().boundsInRoot.bottom <=
                onNodeWithTag(editorLineTag(1)).fetchSemanticsNode().boundsInRoot.top + 1f,
        )
    }

    /** On a phone, typing folds the target, the notices and the problems, and the text gets the room. */
    @Test
    fun typingOnAPhoneGivesTheTextTheRoom() = uiTest(compactLight) {
        val live = EditFixtures.editing()
        setContent { Themed(compactLight) { live.Screen() } }
        val notice = hasText("Flux applies this object", substring = true)
        onNode(notice).assertExists()
        onNodeWithTag(EDITOR_SECTION_TAG).performClick()
        waitForIdle()
        assertEquals(0, onAllNodes(notice).fetchSemanticsNodes().size)
        onNodeWithTag(EDIT_PROBLEMS_FOLDED_TAG).assertExists()
    }

    /** A problem's row opens its line in the editor, the cursor on it, by tap, key or TalkBack's action. */
    @Test
    fun aProblemsRowOpensItsLine() = uiTest(expandedDark) {
        val live = EditFixtures.editing()
        setContent { Themed(expandedDark) { live.Screen() } }
        val step = live.viewModel.state.value.step as EditStep.Editing
        val line = assertNotNull(step.causes.first().line)
        onNode(clickLabel("Edit line $line")).performClick()
        onNodeWithTag(EDITOR_SECTION_TAG).assertIsFocused()
        val field = assertNotNull(live.editor.openField())
        val text = field.text.toString()
        assertEquals(live.editor.text.split('\n')[line - 1], text.substring(field.selection.start).substringBefore('\n'))
    }

    /** Each diff line is one node for TalkBack: what happened, the line, its text. */
    @Test
    fun eachDiffLineIsOneSpokenNode() = uiTest(compactLight) {
        val live = EditFixtures.diff(DiffView.UNIFIED)
        setContent { Themed(compactLight) { live.Screen() } }
        onNode(hasContentDescription("Removed, line ", substring = true) and hasContentDescription("replicas: 2", substring = true))
            .assertExists()
        onNode(hasContentDescription("Added, line ", substring = true) and hasContentDescription("replicas: 3", substring = true))
            .assertExists()
    }

    /** The view chips and the editor's buttons are 48 dp to the touch. */
    @Test
    fun theChipsAndButtonsAreBigEnoughToTouch() = uiTest(compactLight) {
        val live = EditFixtures.diff(DiffView.LIST)
        setContent { Themed(compactLight) { live.Screen() } }
        val least = with(density) { 48.dp.toPx() } - 0.5f
        for (label in listOf("Changes", "Lines", "Back to editing")) {
            val node = onNode(hasText(label) and hasClickAction()).fetchSemanticsNode()
            assertTrue(node.touchBoundsInRoot.height >= least, "$label: ${node.touchBoundsInRoot.height}")
        }
        onNode(hasText("Back to editing") and hasClickAction()).performClick()
        for (label in listOf("Undo", "Redo", "Collapse all")) {
            val node = onNode(hasText(label) and hasClickAction()).fetchSemanticsNode()
            assertTrue(node.touchBoundsInRoot.height >= least, "$label: ${node.touchBoundsInRoot.height}")
        }
    }

    /** Keep theirs and Keep mine are one radio group; Overwrite names its cost; Cancel says where it goes. */
    @Test
    fun theConflictsChoicesAreARadioGroup() = uiTest(compactLight) {
        val live = EditFixtures.conflict()
        setContent { Themed(compactLight) { live.Screen() } }
        val theirs = hasText("Keep theirs") and hasClickAction()
        onNodeWithTag(EDIT_CONFLICT_TAG).performScrollToNode(theirs)
        assertEquals(Role.RadioButton, onNode(theirs).fetchSemanticsNode().config[SemanticsProperties.Role])
        onNode(theirs).assertIsSelected()
        onNodeWithTag(EDIT_CONFLICT_TAG).performScrollToNode(hasText("Overwrite their changes"))
        onNodeWithText("Their version is lost", substring = true).assertExists()
        onNodeWithTag(EDIT_CONFLICT_TAG).performScrollToNode(hasText("Back to editing") and hasClickAction())
        onNode(hasText("Back to editing") and hasClickAction()).performClick()
        assertTrue(live.viewModel.state.value.step is EditStep.Editing)
    }

    private val announced = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun state(step: EditStep, message: EditMessage? = null) =
        EditState(ObjectRef(GroupKind.DEPLOYMENT, "shop", "web"), step, message = message)

    private fun shows(state: EditState, check: DesktopComposeUiTest.() -> Unit) = uiTest(compactLight) {
        setContent { Themed(compactLight) { EditScreen(state, editor = null, onIntent = {}) } }
        check()
    }

    /** Regression: a refused save, a conflict and a finished save were silent, and the screen had no headings. */
    @Test
    fun theTitleIsAHeadingAndAnAnswerInTheEditorNoLiveRegion() = shows(state(EditStep.Editing(), EditMessage.NOT_FINISHED)) {
        onNode(hasText("Edit deployment/web") and isHeading).assertExists()
        // The reader is brought to it (WriteStepsReaderTest).
        onNode(announced).assertDoesNotExist()
    }

    /** No step begins with it: the reader stays where it is, and the message is said from there. */
    @Test
    fun aPromptThatFailedIsAnnounced() = listOf(EditStep.NeedsWindow, EditStep.Editing()).forEach { step ->
        shows(state(step, EditMessage.WINDOW_NOT_OPENED)) {
            assertEquals(1, onAllNodes(announced).fetchSemanticsNodes().size, "$step")
        }
    }

    /** Regression: it promised the same changes, and after a lock the next answer was that the dry run is no longer valid. */
    @Test
    fun aClosedWindowSaysWhenTheChangesAreReviewedAgain() = shows(state(EditStep.Editing(), EditMessage.WINDOW_CLOSED)) {
        val said = onNodeWithText("The write window closed.", substring = true).fetchSemanticsNode().config[SemanticsProperties.Text]
        assertTrue("confirm the same changes" !in said.single().text, "$said")
        assertTrue("review the changes again" in said.single().text, "$said")
    }

    /** A screen reader ends a control's words with a full stop of its own. */
    @Test
    fun aProblemThatOpensItsLineEndsWithoutAFullStop() =
        shows(state(EditStep.Editing(problems = listOf(EditProblem(EditProblem.Kind.SYNTAX, line = 2))))) {
            val row = onNode(hasText("one object.", substring = true) and hasClickAction()).fetchSemanticsNode()
            val said = row.config[SemanticsProperties.ContentDescription].single()
            assertTrue(said.endsWith("one object"), said)
        }

    @Test
    fun aRefusalIsAHeadingAndNoLiveRegion() {
        val cause = LocatedCause(InvalidCause("spec.replicas", "FieldValueInvalid", "words of the server"), 3)
        val refused = listOf(
            EditStep.Editing(problems = listOf(EditProblem(EditProblem.Kind.SYNTAX, line = 2))),
            EditStep.Editing(causes = listOf(cause)),
            EditStep.Editing(causes = listOf(cause), atSave = true),
            EditStep.Editing(refusal = KubeFailure.Server(500, "words of the server"), causes = listOf(cause)),
            EditStep.Editing(rejected = "words of the server"),
        )
        refused.forEach { step ->
            shows(state(step)) {
                // The reader is brought to the title (WriteStepsReaderTest); the server's words are never announced.
                assertTrue(onAllNodes(isHeading).fetchSemanticsNodes().size >= 2, "the screen's and the refusal's: $step")
                onNode(announced).assertDoesNotExist()
            }
        }
    }

    @Test
    fun aDraftThatDoesNotOpenIsAnnounced() {
        listOf(
            EditStep.OpenFailed(failure = null, truncated = true),
            EditStep.DraftGone,
        ).forEach { step -> shows(state(step)) { onNode(announced and isHeading).assertExists("$step") } }
    }

    /** What the user is brought to after Save when someone else changed the object: each part a heading. */
    @Test
    fun thePartsOfAConflictAreHeadings() = uiTest(compactLight) {
        val live = EditFixtures.conflict()
        setContent { Themed(compactLight) { live.Screen() } }
        assertTrue(onAllNodes(isHeading).fetchSemanticsNodes().size >= 4, "the title, the conflict, theirs and mine")
    }
}
