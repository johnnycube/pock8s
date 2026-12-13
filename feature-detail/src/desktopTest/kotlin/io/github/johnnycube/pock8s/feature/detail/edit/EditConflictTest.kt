package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The acceptance test of M4-1 (backlog): on a fake cluster, the object changes between open and save; the conflict view
 * shows it, the rebase puts the edit on the current version, a new dry run and confirmation follow, and the save
 * succeeds. An overwrite of their change asks for the object's name.
 */
@OptIn(ExperimentalTestApi::class)
class EditConflictTest {
    @Test
    fun aConcurrentChangeIsShownAndResolvable() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        setContent { Themed(compactLight) { live.Screen() } }
        edit("image: nginx:1.25", "image: nginx:1.27")
        onNodeWithText("Review changes").performClick()
        onNodeWithText("spec.template.spec.containers[web].image").assertExists()

        // Someone else scales the deployment between the dry run and the save.
        live.server.change(replicas = 5)
        save().performClick()

        onNodeWithText("The object changed since you opened it").assertExists()
        onNodeWithText("Changed by others since you opened it").assertExists()
        onNodeWithText("spec.replicas", substring = true).assertExists()
        onNodeWithText("applies as it is").assertExists()
        assertEquals(1, live.server.writes.sent.size, "the stale save, refused, and nothing else")

        conflictAction("Keep my edit on the current version").performClick()
        onNodeWithText("Rebased on the current version", substring = true).assertExists()
        assertEquals(EditCluster.text(8, 5, "nginx:1.27"), live.viewModel.editor!!.text)

        // A new dry run and a new confirmation: the rebase sent nothing.
        onNodeWithText("Review changes").performClick()
        save().performClick()
        onNodeWithText("Saved").assertExists()
        assertEquals(EditCluster.Server(9, 5, "nginx:1.27"), live.server.server)
        assertEquals(2, live.server.writes.sent.size)
    }

    @Test
    fun anOverwriteOfTheirChangeNeedsTheTypedName() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        setContent { Themed(compactLight) { live.Screen() } }
        edit("image: nginx:1.25", "image: nginx:1.27")
        onNodeWithText("Review changes").performClick()
        live.server.change(image = "nginx:1.26")
        save().performClick()

        onNodeWithText("Both changed").assertExists()
        conflictAction("Overwrite their changes").performClick()
        onNodeWithText("saving now asks for the object's name", substring = true).assertExists()
        assertIs<EditStep.Editing>(live.viewModel.state.value.step)

        onNodeWithText("Review changes").performClick()
        // The typed name and Save stay below the diff, in reach without scrolling.
        val name = onNode(hasSetTextAction())
        name.performTextInput("wbe")
        save().assertIsNotEnabled()
        name.performTextReplacement("web")
        save().assertIsEnabled().performClick()
        onNodeWithText("Saved").assertExists()
        assertEquals(EditCluster.Server(9, 2, "nginx:1.27"), live.server.server)
    }

    /**
     * A webhook's 409 as the write channel tells it for a Secret that exists (M4-8 A4b): one plain refusal with the
     * webhook's name, never the conflict view, never owners, nothing to rebase or force over.
     */
    @Test
    fun aWebhooksConflictIsAPlainRefusal() = uiTest(compactLight) {
        val live = EditFixtures.Live()
        val hidden = "(message hidden: it may quote the Secret's stored values)"
        live.server.dryRunFailure = KubeFailure.AdmissionDenied(
            409,
            "admission webhook \"guard.example.com\" denied the request: $hidden",
            listOf(InvalidCause(null, "FieldManagerConflict", hidden)),
            byWebhookOrPolicy = true,
        )
        setContent { Themed(compactLight) { live.Screen() } }
        edit("image: nginx:1.25", "image: nginx:1.27")
        onNodeWithText("Review changes").performClick()

        onNodeWithTag(EDIT_REFUSAL_TAG).assertExists()
        onNodeWithText("The server refused the dry run.").assertExists()
        onNodeWithText("admission control refused it (409)", substring = true).assertExists()
        onNodeWithText("admission webhook \"guard.example.com\" denied the request", substring = true).assertExists()
        onNodeWithTag(EDIT_CONFLICT_TAG).assertDoesNotExist()
        onNodeWithText("The object changed since you opened it").assertDoesNotExist()
        onNodeWithText("Other field managers own", substring = true).assertDoesNotExist()
        onNodeWithText("Overwrite their changes").assertDoesNotExist()
        assertIs<EditStep.Editing>(live.viewModel.state.value.step)
        assertTrue(live.server.writes.sent.isEmpty(), "a refused dry run sends nothing more")
    }

    private fun DesktopComposeUiTest.edit(old: String, new: String) {
        val field = onNodeWithTag(EDITOR_SECTION_TAG)
        val text = field.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        assertTrue(old in text)
        field.performTextReplacement(text.replace(old, new))
        waitForIdle()
    }

    private fun DesktopComposeUiTest.save(): SemanticsNodeInteraction = onNode(hasText("Save deployment web") and hasClickAction())

    private fun DesktopComposeUiTest.conflictAction(label: String): SemanticsNodeInteraction {
        onNodeWithTag(EDIT_CONFLICT_TAG).performScrollToNode(hasText(label) and hasClickAction())
        return onNode(hasText(label) and hasClickAction() and hasAnyAncestorTagged(EDIT_CONFLICT_TAG))
    }

    private fun hasAnyAncestorTagged(tag: String) = androidx.compose.ui.test.hasAnyAncestor(hasTestTag(tag))
}
