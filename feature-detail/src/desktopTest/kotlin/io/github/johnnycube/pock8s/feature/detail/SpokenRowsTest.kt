package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.feature.detail.edit.BeforeAfter
import io.github.johnnycube.pock8s.feature.detail.edit.DiffView
import io.github.johnnycube.pock8s.feature.detail.edit.EditCluster
import io.github.johnnycube.pock8s.feature.detail.edit.EditFixtures
import io.github.johnnycube.pock8s.feature.detail.edit.EditIntent
import io.github.johnnycube.pock8s.feature.detail.edit.EditScreen
import io.github.johnnycube.pock8s.feature.detail.edit.EditStep
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyFixtures
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDocument
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlViewer
import io.github.johnnycube.pock8s.feature.detail.yaml.editorLineTag
import io.github.johnnycube.pock8s.feature.detail.yaml.yamlLineTag
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import io.github.johnnycube.pock8s.ui.yaml.MaskedTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One stop of a screen reader for what is read as one: a change, a line of YAML, an event. */
@OptIn(ExperimentalTestApi::class)
class SpokenRowsTest {
    private val reader = TestReader()

    private fun SemanticsNode.words(): List<String> = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    /** The words of each stop that has any, as a screen reader finds them. */
    private fun DesktopComposeUiTest.stops(): List<String> =
        onAllNodes(
            SemanticsMatcher("a stop with words") {
                it.words().isNotEmpty()
            },
        ).fetchSemanticsNodes().map { it.words().joinToString(", ") }

    private fun DesktopComposeUiTest.line(tag: String): SemanticsNode = onNodeWithTag(tag).fetchSemanticsNode()

    private fun state(node: SemanticsNode): String? = node.config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun aChangeOfAnEditIsOneStopThatSaysItsPathAndItsValues() = uiTest(compactLight) {
        val live = EditFixtures.diff(DiffView.LIST)
        setContent { Themed(compactLight) { live.Screen() } }
        val change = stops().single { "spec.replicas" in it }
        assertTrue("from 2 to 3" in change, change)
        assertTrue("replicas" in change && stops().none { it == "2" || it == "3" }, "${stops()}")
    }

    /** Each value is cut as it is drawn, with the count of what was cut: a long old one does not take the new one's words. */
    @Test
    fun aLongValueBeforeLeavesTheOneAfter() = uiTest(compactLight) {
        setContent { Themed(compactLight) { BeforeAfter("b".repeat(1100), "after\u202Eit") } }
        assertEquals("from ${"b".repeat(256)} 844 more characters to after‹U+202E›it", stops().single())
    }

    @Test
    fun aChangeOfAnApplyIsOneStopThatSaysItsPathAndItsValues() = uiTest(compactLight) {
        val live = ApplyFixtures.reviewChange()
        setContent { Themed(compactLight) { live.Screen() } }
        assertTrue(stops().any { "." in it && "from " in it && " to " in it }, "${stops()}")
    }

    /** Theirs and mine are two columns: each is read as one. */
    @Test
    fun aConflictingFieldIsOneStop() = uiTest(compactLight) {
        val live = EditFixtures.conflict()
        setContent { Themed(compactLight) { live.Screen() } }
        val (both, one) = stops().filter { "nginx:1.25" in it }.partition { "Theirs" in it }
        assertTrue(one.isNotEmpty() && one.all { "from " in it }, "$one")
        assertTrue("image" in both.single() && "nginx:1.26" in both.single() && "nginx:1.27" in both.single(), "$both")
    }

    @Test
    fun anEventIsOneStop() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.deploymentEvents(), ScreenshotSize.COMPACT) } }
        val event = stops().single { "FailedCreate" in it }
        for (words in listOf(
            "Warning",
            "4 times",
            "2 minutes ago",
            "exceeded quota",
        )) {
            assertTrue(words in event, "\"$words\" in \"$event\"")
        }
    }

    /** It only shows the order; the names on both sides are the stops. */
    @Test
    fun theSignBetweenTheOwnersIsNoStop() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.podOverview(), ScreenshotSize.COMPACT) } }
        assertTrue(stops().none { it.trim() == "›" }, "${stops()}")
    }

    private val yaml = "apiVersion: v1\nspec:\n  replicas: 2\n  paused: true\nstatus: ok\n"

    private fun DesktopComposeUiTest.viewer() {
        setContent { Themed(compactLight) { reader.Provide { YamlViewer(YamlDocument.parse(yaml), onCopy = {}) } } }
        waitForIdle()
    }

    /** With words of its own: of a row partly scrolled out only those are left. */
    @Test
    fun aLineOfYamlIsOneStopWithItsNumber() = uiTest(compactLight) {
        viewer()
        assertEquals("3, replicas: 2", line(yamlLineTag(2)).words().single())
        assertEquals("2, spec:", line(yamlLineTag(1)).words().single())
        assertEquals(emptyList(), stops().filter { it == "3" || it == "replicas: 2" })
    }

    @Test
    fun aFoldSaysItsStateAndItsChange() = uiTest(compactLight) {
        viewer()
        assertEquals("Expanded", state(line(yamlLineTag(1))))
        assertEquals(null, state(line(yamlLineTag(2))), "nothing to fold")
        onNodeWithTag(yamlLineTag(1)).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals("Collapsed", state(line(yamlLineTag(1))))
        assertTrue("2 lines" in line(yamlLineTag(1)).words().single(), "${line(yamlLineTag(1)).words()}")
    }

    /**
     * TalkBack taps the middle of the line it is on. The line's fold above takes touches 48 dp high, and lines are lower: a
     * tap in the plain line's upper part closed the fold.
     */
    @Test
    fun aTapOnAPlainLineDoesNotCloseTheFoldAbove() = uiTest(compactLight) {
        viewer()
        for (part in listOf(0.1f, 0.5f)) {
            onNodeWithTag(yamlLineTag(2)).performTouchInput { click(Offset(width / 2f, height * part)) }
            waitForIdle()
            assertEquals(1, onAllNodesWithTag(yamlLineTag(2)).fetchSemanticsNodes().size, "still open after a tap at $part of the line")
        }
    }

    @Test
    fun aLineOfTheEditorIsOneStopWithItsNumber() = uiTest(compactLight) {
        val long = "metadata:\n  name: a\n" + (0 until 400).joinToString("") { "k$it: v\n" }
        val editor = SectionYamlEditor(long, onChange = {})
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        assertEquals("1, metadata:", line(editorLineTag(0)).words().single())
    }

    /** The token stands for a value the app hides; its own spelling means nothing to anyone. */
    @Test
    fun theOpenBlockSaysMaskedAndNotTheToken() = uiTest(compactLight) {
        val token = "${MaskedTokens.MARKER}0123456789abcdef0123456789abcdef:0${MaskedTokens.CLOSE}"
        val text = "data:\n  password: $token\n  user: plain\n"
        val editor = SectionYamlEditor(text, onChange = {})
        setContent { Themed(compactLight) { editor.Content(Modifier.fillMaxSize()) } }
        val said = line(EDITOR_SECTION_TAG).config[SemanticsProperties.EditableText].text
        assertTrue("0123456789abcdef" !in said && "masked:" !in said, said)
        assertTrue("hidden" in said || "masked" in said, said)
        assertEquals(text.dropLast(1).length, said.length, "the cursor's places stay")
    }

    private val announced = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    /** The reader is brought to the title: a live region as well would say it a second time. */
    @Test
    fun aResultTheReaderIsBroughtToIsNoLiveRegion() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        var step by mutableStateOf<EditStep?>(null)
        reader.attach(this)
        setContent {
            Themed(compactLight) {
                reader.ProvideScreen {
                    val state by live.viewModel.state.collectAsState()
                    EditScreen(step?.let { state.copy(step = it) } ?: state, live.viewModel.editor, onIntent = {})
                }
            }
        }
        readerSettles()
        for ((next, title) in listOf(EditStep.Saved(differences = 0, pending = false) to "Saved", EditStep.Unknown to "Outcome unknown")) {
            step = EditStep.Saving
            readerSettles()
            step = next
            readerSettles()
            assertTrue(reader.on.orEmpty().contains(title), "${reader.on}")
            onNode(hasText(title, substring = true) and announced).assertDoesNotExist()
        }
    }

    @Test
    fun theConflictsTitleIsNoLiveRegion() = uiTest(compactLight) {
        val live = EditFixtures.Live(EditCluster())
        reader.attach(this)
        setContent { Themed(compactLight) { reader.ProvideScreen { live.Screen() } } }
        readerSettles()
        live.type("image: nginx:1.25", "image: nginx:1.27")
        waitForIdle()
        val review = live.review()
        readerSettles()
        live.server.change(replicas = 5, image = "nginx:1.26")
        live.viewModel.onIntent(
            EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)),
        )
        readerSettles()
        val title = reader.on.orEmpty()
        assertTrue(title.isNotEmpty() && !title.startsWith("Save"), title)
        onNode(hasText(title) and announced).assertDoesNotExist()
    }

    @Test
    fun theUnknownOutcomeOfAnApplyIsNoLiveRegion() = uiTest(compactLight) {
        val live = ApplyFixtures.unknown()
        setContent { Themed(compactLight) { live.Screen() } }
        onNode(hasText("Outcome unknown") and !hasClickAction()).assertExists()
        onNode(hasText("Outcome unknown") and announced).assertDoesNotExist()
    }
}
