package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.expandedLight
import io.github.johnnycube.pock8s.feature.detail.mediumLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The apply screen with a screen reader and by touch, and its fields inside the keyboard privacy the app provides. */
@OptIn(ExperimentalTestApi::class)
class ApplyAccessibilityTest {
    private fun descriptions(nodes: List<androidx.compose.ui.semantics.SemanticsNode>): List<String> =
        nodes.map { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString() }

    /** Each object is one stop that says its kind, its name, its namespace and where it comes from, and its status. */
    @Test
    fun eachRowIsOneNodeWithKindNameNamespaceAndStatus() = uiTest(expandedLight) {
        val live = ApplyFixtures.Live().apply { paste(ApplyCluster.TWO) }
        setContent { Themed(expandedLight) { live.Screen() } }
        val rows = onAllNodesWithTag(APPLY_OBJECT_TAG).fetchSemanticsNodes()
        assertEquals(
            listOf("Deployment, web, shop (default), not previewed", "ConfigMap, settings, in other, not in shop, not previewed"),
            descriptions(rows),
        )
        assertTrue(rows.all { it.children.isEmpty() }, "one node each")
    }

    /** Every status is a word, not a colour: the nine of the vocabulary, each read out. */
    @Test
    fun statusesAreWords() = uiTest(expandedLight) {
        setContent {
            Themed(expandedLight) {
                ApplyScreen(ApplyFixtures.statusesState(), ApplyFixtures.statusesEditor(), onIntent = {}, onPaste = {}, onOpenFile = {})
            }
        }
        val spoken = descriptions(onAllNodesWithTag(APPLY_OBJECT_TAG).fetchSemanticsNodes())
        val words =
            listOf("problems (2)", "not previewed", "new", "changes (3)", "no change", "applied", "conflict", "failed", "unknown, check it")
        assertEquals(words.size, spoken.size)
        // Each row's description ends with its status in words; "unknown, check it" holds a comma itself.
        spoken.zip(words).forEach { (description, word) -> assertTrue(description.endsWith(", $word"), description) }
    }

    /** The editor's open block and the namespace filter: every field of the screen sits inside the keyboard privacy. */
    @Test
    fun everyFieldSitsInsideTheKeyboardPrivacy() = uiTest(compactLight) {
        val privacy = MarkingKeyboardPrivacy()
        val live = ApplyFixtures.Live().apply { paste(ApplyCluster.TWO) }
        setContent { Themed(compactLight) { privacy.Provide { live.Screen() } } }
        val private = hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG))
        onNode(hasTestTag(EDITOR_SECTION_TAG) and private).assertExists()

        live.viewModel.onIntent(ApplyIntent.ChooseNamespace(true))
        waitForIdle()
        onNode(hasTestTag(APPLY_NAMESPACE_FILTER_TAG) and private).assertExists()
        val fields = onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().size
        val privateFields = onAllNodes(androidx.compose.ui.test.hasSetTextAction() and private).fetchSemanticsNodes().size
        assertEquals(fields, privateFields, "no field outside it")
    }

    /** The rows, the current object's line, the namespace and the sheet's buttons are 48 dp to the touch. */
    @Test
    fun objectTargetsAreBigEnoughToTouch() = uiTest(compactLight) {
        val live = ApplyFixtures.three()
        setContent { Themed(compactLight) { live.Screen() } }
        val least = with(density) { 48.dp.toPx() } - 0.5f
        fun check(matcher: SemanticsMatcher) {
            val nodes = onAllNodes(matcher).fetchSemanticsNodes()
            assertTrue(nodes.isNotEmpty(), matcher.description)
            for (node in nodes) {
                assertTrue(node.touchBoundsInRoot.height >= least, "${matcher.description}: ${node.touchBoundsInRoot.height}")
            }
        }
        check(hasTestTag(APPLY_CURRENT_TAG))
        check(hasContentDescription("Default namespace: ", substring = true))
        check(hasContentDescription("Back"))
        onNodeWithTag(APPLY_CURRENT_TAG).performClick()
        onNodeWithTag(APPLY_SHEET_TAG).assertExists()
        check(hasTestTag(APPLY_OBJECT_TAG))
        check(hasText("Previous") and hasClickAction())
        check(hasText("Next") and hasClickAction())
        check(hasContentDescription("Close"))
    }

    @Test
    fun startTargetsAreBigEnoughToTouch() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        setContent { Themed(compactLight) { live.Screen() } }
        val least = with(density) { 48.dp.toPx() } - 0.5f
        for (tag in listOf(APPLY_PASTE_TAG, APPLY_OPEN_FILE_TAG, APPLY_START_EMPTY_TAG)) {
            val node = onNodeWithTag(tag).fetchSemanticsNode()
            assertTrue(node.touchBoundsInRoot.height >= least, "$tag: ${node.touchBoundsInRoot.height}")
        }
        assertTrue(onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().isEmpty(), "no text field on the start")
    }

    /** A problem's row is one target that opens its line. */
    @Test
    fun aProblemOpensItsLine() = uiTest(expandedLight) {
        val live = ApplyFixtures.problems()
        setContent { Themed(expandedLight) { live.Screen() } }
        val rows = onAllNodesWithTag(APPLY_PROBLEM_TAG).fetchSemanticsNodes()
        assertEquals(2, rows.size)
        val least = with(density) { 48.dp.toPx() } - 0.5f
        assertTrue(rows.all { it.touchBoundsInRoot.height >= least })
        onNode(hasTestTag(APPLY_PROBLEM_TAG) and hasClickLabel("Open line 14")).assertExists()
    }

    /** A problem's path is the manifest's text: drawn escaped, a bidi override shown as its code point. */
    @Test
    fun aProblemsPathIsDrawnAsUntrustedText() = uiTest(expandedLight) {
        val live = ApplyFixtures.Live(
            ApplyCluster().apply {
                problems = mapOf(0 to listOf(ManifestProblem(ManifestProblem.Kind.DUPLICATE_KEY, line = 4, path = "metadata.\u202Eeman")))
            },
        ).apply { paste(ApplyCluster.TWO) }
        setContent { Themed(expandedLight) { live.Screen() } }
        onNodeWithText("metadata.‹U+202E›eman", substring = true).assertExists()
        val texts = onAllNodes(SemanticsMatcher("any text") { true }).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }
        assertTrue(texts.none { '\u202E' in it }, "no raw override in any text")
    }

    /** A name with a bidi override is read out escaped, on the row and on the namespace button alike. */
    @Test
    fun rowsAndTheNamespaceSpeakTheEscapedText() = uiTest(expandedLight) {
        val live = ApplyFixtures.Live(namespace = "sh\u202Eop").apply { paste(ApplyCluster.TWO.replace("name: web", "name: web\u202Etxt")) }
        setContent { Themed(expandedLight) { live.Screen() } }
        val rows = descriptions(onAllNodesWithTag(APPLY_OBJECT_TAG).fetchSemanticsNodes())
        assertEquals("Deployment, web‹U+202E›txt, sh‹U+202E›op (default), not previewed", rows.first())
        assertTrue(rows.none { '\u202E' in it }, rows.toString())
        val button = descriptions(onAllNodes(hasContentDescription("Default namespace: ", substring = true)).fetchSemanticsNodes())
        // "change" is the word of the tap, which a screen reader says itself: not in the description too.
        assertEquals(listOf("Default namespace: sh‹U+202E›op"), button)
    }

    /** "Apply that one first": a problem that names another object takes the tap there, even when it has a line. */
    @Test
    fun aProblemThatNamesAnotherObjectSelectsIt() = uiTest(expandedLight) {
        val live = ApplyFixtures.Live(
            ApplyCluster().apply {
                problems = mapOf(2 to listOf(ManifestProblem(ManifestProblem.Kind.DUPLICATE_OBJECT, line = 14, document = 1)))
            },
        ).apply {
            paste(ApplyCluster.THREE)
            viewModel.onIntent(ApplyIntent.Select(2))
        }
        setContent { Themed(expandedLight) { live.Screen() } }
        onNode(hasTestTag(APPLY_PROBLEM_TAG) and hasClickLabel("Open object 2")).performClick()
        assertEquals(1, live.viewModel.state.value.selected)
    }

    /** On a medium window the list can be folded away: the problems say whose they are. */
    @Test
    fun theProblemsNameTheirObjectOnAMediumWindow() = uiTest(mediumLight) {
        val live = ApplyFixtures.problems()
        setContent { Themed(mediumLight) { live.Screen() } }
        onNodeWithTag(APPLY_PROBLEMS_TITLE_TAG).assert(hasText("Problems of ConfigMap settings"))
    }

    private fun hasClickLabel(label: String) = SemanticsMatcher("click label $label") {
        it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == label
    }

    /** Regression: the list of objects over the editor is a sheet too; Back closed the manifest under it. */
    @Test
    fun systemBackClosesTheListOfObjects() = uiTest(compactLight) {
        val live = ApplyFixtures.problems()
        val back = BackTester()
        setContent { Themed(compactLight) { back.Provide { live.Screen() } } }
        live.viewModel.onIntent(ApplyIntent.ShowList(true))
        waitForIdle()
        onNodeWithTag(APPLY_SHEET_TAG).assertExists()
        assertTrue(back.press())
        waitForIdle()
        onNodeWithTag(APPLY_SHEET_TAG).assertDoesNotExist()
        assertTrue(live.viewModel.state.value.inObjects, "the manifest stays open")
    }
}
