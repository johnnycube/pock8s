package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.feature.detail.edit.EditCluster
import io.github.johnnycube.pock8s.feature.detail.edit.EditFixtures
import io.github.johnnycube.pock8s.feature.detail.edit.EditIntent
import io.github.johnnycube.pock8s.feature.detail.edit.EditMessage
import io.github.johnnycube.pock8s.feature.detail.edit.EditScreen
import io.github.johnnycube.pock8s.feature.detail.edit.EditStep
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyCluster
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyFixtures
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyIntent
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyStep
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Edit YAML and Apply show their steps in one screen: a screen reader is on the title of each new one. */
@OptIn(ExperimentalTestApi::class)
class WriteStepsReaderTest {
    private val reader = TestReader()

    private fun DesktopComposeUiTest.edit(live: EditFixtures.Live) {
        reader.attach(this)
        setContent { Themed(compactLight) { reader.ProvideScreen { live.Screen() } } }
        readerSettles()
        assertEquals(emptyList(), reader.brought, "the shell brings the reader to a screen that opens")
    }

    @Test
    fun theReviewOfAnEditIsReadFromItsTitle() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        edit(live)
        live.type("replicas: 2", "replicas: 3")
        // A change of the text ends a review.
        waitForIdle()
        live.review()
        readerSettles()
        assertTrue(reader.on.orEmpty().startsWith("Save"), "${reader.on}")
        reader.goTo(null)
        live.viewModel.onIntent(EditIntent.BackToEditor)
        readerSettles()
        assertTrue(reader.on.orEmpty().startsWith("Edit "), "${reader.on}")
    }

    @Test
    fun aReadOnlyClusterIsSaidWhereTheReviewWasAskedFor() = uiTest(compactLight) {
        val rig = EditRig()
        val live = EditFixtures.Live(EditCluster(rig, rig.prod.profile.id))
        edit(live)
        live.type("replicas: 2", "replicas: 3")
        // A change of the text ends a review.
        waitForIdle()
        live.viewModel.onIntent(EditIntent.Review)
        readerSettles()
        assertTrue(reader.on.orEmpty().endsWith("is read-only"), "${reader.on}")
    }

    /** The editor is there again after the check, with what the server said above it. */
    @Test
    fun aRefusedReviewIsReadFromItsTitle() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        var checking by mutableStateOf(false)
        reader.attach(this)
        setContent {
            Themed(compactLight) {
                reader.ProvideScreen {
                    val state by live.viewModel.state.collectAsState()
                    EditScreen(if (checking) state.copy(step = EditStep.Checking) else state, live.viewModel.editor, onIntent = {})
                }
            }
        }
        live.server.dryRunFailure = KubeFailure.Forbidden(AccessQuery("update", "apps", "deployments"), "shop", null)
        live.type("replicas: 2", "replicas: 3")
        waitForIdle()
        checking = true
        live.viewModel.onIntent(EditIntent.Review)
        readerSettles()
        assertEquals(emptyList(), reader.brought, "while the server is asked")
        checking = false
        readerSettles()
        assertEquals("The server refused the dry run", reader.on)
    }

    /** A check that ends before a frame showed it: the screen goes from the editor to the editor, and the reader still moves. */
    @Test
    fun aReviewRefusedAtOnceIsReadFromItsTitle() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        edit(live)
        live.type("replicas: 2", "replicas: [2")
        waitForIdle()
        val titles = List(2) {
            reader.goTo(null)
            live.viewModel.onIntent(EditIntent.Review)
            readerSettles()
            assertEquals("Problems", reader.on)
            onNodeWithText("Problems").fetchSemanticsNode().id
        }
        // A reader says nothing of a node it is on already.
        assertNotEquals(titles.first(), titles.last(), "the second refusal has a title of its own")
    }

    private fun DesktopComposeUiTest.liveRegions(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    /** The reader is brought to the message above the editor, so no live region says it too; the same answer again is new. */
    @Test
    fun aMessageAboveTheEditorIsSaidOnce() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        edit(live)
        val messages = List(2) {
            reader.goTo(null)
            live.viewModel.onIntent(EditIntent.Review)
            readerSettles()
            assertEquals(EditMessage.UNCHANGED, live.viewModel.state.value.message)
            val on = reader.on.orEmpty()
            assertTrue(on.isNotEmpty() && reader.brought.all { it == on }, "${reader.brought}")
            assertEquals(emptyList(), liveRegions())
            onNodeWithText(on).fetchSemanticsNode().id
        }
        assertNotEquals(messages.first(), messages.last(), "a reader says nothing of a sentence it is on already")
    }

    /** Over the review the reader goes to the review's title, so the message is said from where it stands. */
    @Test
    fun aMessageOverTheReviewIsSaidBesideItsTitle() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        edit(live)
        live.type("replicas: 2", "replicas: 3")
        waitForIdle()
        val review = live.review()
        readerSettles()
        live.server.saveResult = WriteResult.Lapsed
        reader.goTo(null)
        live.viewModel.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        readerSettles()
        assertEquals(EditMessage.LAPSED, live.viewModel.state.value.message)
        assertTrue(reader.on.orEmpty().startsWith("Save"), "${reader.on}")
        assertEquals(1, liveRegions().size, "${liveRegions()}")
    }

    /** As over the review of an edit: the reader goes to the review's title, and the message is said from where it stands. */
    @Test
    fun aMessageOverTheReviewOfAnApplyIsSaidBesideItsTitle() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        reader.attach(this)
        setContent { Themed(compactLight) { reader.ProvideScreen { live.Screen() } } }
        live.paste(ApplyCluster.TWO)
        readerSettles()
        live.viewModel.onIntent(ApplyIntent.Review)
        readerSettles()
        assertEquals(emptyList(), liveRegions())
        live.server.applyResult = WriteResult.Lapsed
        val messages = List(2) {
            reader.goTo(null)
            val review = live.viewModel.state.value.step as ApplyStep.Review
            live.viewModel.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
            readerSettles()
            assertEquals(EditMessage.LAPSED, live.viewModel.state.value.message)
            assertTrue(reader.on.orEmpty().startsWith("Apply deployment"), "${reader.on}")
            onNodeWithText(liveRegions().single()).fetchSemanticsNode().id
        }
        assertNotEquals(messages.first(), messages.last(), "the second lapse is said too")
    }

    /** The prompt's answer begins no step: the reader stays, and hears it once. */
    @Test
    fun aWindowThatDidNotOpenIsSaidOverTheReviewOfAnApply() = uiTest(compactLight) {
        val live = ApplyFixtures.Live(ApplyCluster { it.prod.id })
        val rig = live.server.rig
        runBlocking { rig.openWindow() }
        reader.attach(this)
        setContent { Themed(compactLight) { reader.ProvideScreen { live.Screen() } } }
        live.paste(ApplyCluster.TWO)
        readerSettles()
        live.viewModel.onIntent(ApplyIntent.Review)
        readerSettles()
        val review = live.viewModel.state.value.step as ApplyStep.Review
        rig.authority.window.close(live.server.cluster)
        live.viewModel.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt, held = true)))
        readerSettles()
        rig.reauth = { Outcome.Failure(KubeFailure.Unreachable("no prompt")) }
        failsTwice({ live.viewModel.onIntent(ApplyIntent.OpenWindow) }) { live.viewModel.state.value.message }
    }

    /** A live region says nothing of words that stay, so the second failure needs a node of its own. */
    private fun DesktopComposeUiTest.failsTwice(openWindow: () -> Unit, message: () -> EditMessage?) {
        val messages = List(2) {
            reader.goTo("Open")
            openWindow()
            readerSettles()
            assertEquals(EditMessage.WINDOW_NOT_OPENED, message())
            assertEquals("Open", reader.on, "the reader stays")
            assertEquals(1, liveRegions().size, "${liveRegions()}")
            onNodeWithText(liveRegions().single()).fetchSemanticsNode().id
        }
        assertNotEquals(messages.first(), messages.last(), "the second failure is said too")
    }

    @Test
    fun aWindowThatDidNotOpenIsSaidEachTimeInEditYaml() = uiTest(compactLight) {
        val rig = EditRig()
        val live = EditFixtures.Live(EditCluster(rig, rig.prod.profile.id))
        edit(live)
        live.type("replicas: 2", "replicas: 3")
        waitForIdle()
        live.viewModel.onIntent(EditIntent.Review)
        readerSettles()
        assertEquals(EditStep.NeedsWindow, live.viewModel.state.value.step)
        rig.reauth = { Outcome.Failure(KubeFailure.Unreachable("no prompt")) }
        failsTwice({ live.viewModel.onIntent(EditIntent.OpenWindow) }) { live.viewModel.state.value.message }
    }

    @Test
    fun anApplyRefusedAtOnceIsReadFromItsResult() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        reader.attach(this)
        setContent { Themed(compactLight) { reader.ProvideScreen { live.Screen() } } }
        live.paste(ApplyCluster.TWO)
        readerSettles()
        live.server.dryRunFailure = KubeFailure.Forbidden(AccessQuery("patch", "apps", "deployments"), "shop", null)
        val results = List(2) {
            reader.goTo(null)
            live.viewModel.onIntent(ApplyIntent.Review)
            readerSettles()
            assertEquals("The server refused the dry run.", reader.on)
            onNodeWithText("The server refused the dry run.").fetchSemanticsNode().id
        }
        assertNotEquals(results.first(), results.last())
    }

    @Test
    fun applyIsReadFromEachStepsTitle() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        reader.attach(this)
        setContent { Themed(compactLight) { reader.ProvideScreen { live.Screen() } } }
        readerSettles()
        assertEquals(emptyList(), reader.brought)
        live.paste(ApplyCluster.TWO)
        readerSettles()
        assertEquals("Apply a manifest", reader.on)
        onNodeWithTag(ANNOUNCEMENT_TAG).assertContentDescriptionEquals("2 objects")
        reader.goTo(null)
        live.viewModel.onIntent(ApplyIntent.Review)
        readerSettles()
        assertTrue(reader.on.orEmpty().startsWith("Apply deployment"), "${reader.on}")
        live.viewModel.onIntent(
            ApplyIntent.Confirm(Confirmation.DiffAccepted((live.viewModel.state.value.step as ApplyStep.Review).preview.receipt)),
        )
        readerSettles()
        assertEquals("Applied. The server stored the object.", reader.on)
    }
}
