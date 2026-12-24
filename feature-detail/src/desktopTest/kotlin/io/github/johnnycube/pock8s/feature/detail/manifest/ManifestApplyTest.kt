package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.guard.TYPED_CONFIRMATION_TAG
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The acceptance tests of creating or applying from a manifest, through the screen: the Review button, the dry run's
 * diff and the confirmation the sheet makes with its receipt, on [ApplyCluster]'s fakes with one write authority.
 * Nothing is confirmed but by a tap on the sheet's button.
 */
@OptIn(ExperimentalTestApi::class)
class ManifestApplyTest {
    private val settings = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")

    private fun androidx.compose.ui.test.ComposeUiTest.applyButton(name: String = "settings"): SemanticsNodeInteraction =
        onNode(hasText("Apply configmap $name") and hasClickAction())

    /**
     * A cluster never pinned: the paste is not taken, and the notice and a failed read offer Review server, which opens
     * the cluster's server trust ("First connection"), not Try again, which would fail the same way.
     */
    @Test
    fun aClusterNeverPinnedOffersReviewServer() = uiTest(compactLight) {
        val untrusted = KubeFailure.TlsUntrusted(notPinnedYet = true)
        val live = ApplyFixtures.Live()
        live.server.rig.sessions.failures[live.server.cluster] = untrusted
        setContent { Themed(compactLight) { live.Screen() } }
        live.paste(SETTINGS)
        waitForIdle()
        onNode(hasText("Review server") and hasClickAction()).performClick()
        assertEquals(listOf<Route>(Route.ServerTrust(live.server.cluster)), live.navigator.drilled)

        live.server.rig.sessions.failures.remove(live.server.cluster)
        live.server.port.reading = { _, _ -> Outcome.Failure(untrusted) }
        live.paste(SETTINGS)
        waitForIdle()
        onNodeWithText("Try again").assertDoesNotExist()
        onNode(hasText("Review server") and hasClickAction()).performClick()
        assertEquals(2, live.navigator.drilled.count { it == Route.ServerTrust(live.server.cluster) })
    }

    @Test
    fun aManifestIsAppliedThroughDryRunDiffReceiptAndConfirmation() = uiTest(compactLight) {
        val live = ApplyFixtures.Live()
        setContent { Themed(compactLight) { live.Screen() } }
        live.paste(SETTINGS)
        waitForIdle()

        onNodeWithTag(APPLY_REVIEW_BUTTON_TAG).performClick()
        waitForIdle()
        onNodeWithTag(APPLY_REVIEW_TAG).assertExists()
        onNodeWithText("The object does not exist yet", substring = true).assertExists()
        assertTrue(live.server.writes.sent.isEmpty())
        applyButton().performClick()
        waitForIdle()

        val dryRun = live.server.writes.dryRuns.single()
        val sent = live.server.writes.sent.single()
        assertEquals(dryRun.body, sent.body, "the send carries the dry run's bytes")
        assertFalse("resourceVersion" in sent.body.orEmpty())
        onNodeWithText("Applied.", substring = true).assertExists()

        // The same manifest with one value changed: an existing object, its version in the body, one change listed.
        live.paste(SETTINGS.replace("mode: fast", "mode: slow"))
        waitForIdle()
        onNodeWithTag(APPLY_REVIEW_BUTTON_TAG).performClick()
        waitForIdle()
        onNodeWithText("data.mode", substring = true).assertExists()
        assertEquals(1, (live.viewModel.state.value.step as ApplyStep.Review).preview.diff.entries.size)
        applyButton().performClick()
        waitForIdle()
        assertEquals(2, live.server.writes.sent.size)
        assertTrue("\"resourceVersion\":\"1\"" in live.server.writes.sent.last().body.orEmpty())
        assertEquals(ObjectStatus.Applied, live.viewModel.state.value.objects.single().status)
    }

    @Test
    fun aFieldManagerConflictOffersForceOnlyAsItsOwnT3Step() = uiTest(compactLight) {
        val live = ApplyFixtures.Live()
        live.server.store(settings, SETTINGS)
        live.server.owners[settings] = listOf(FieldManagerConflict(".data.mode", "helm-controller", "Apply"))
        setContent { Themed(compactLight) { live.Screen() } }
        live.paste(SETTINGS.replace("mode: fast", "mode: slow"))
        waitForIdle()

        onNodeWithTag(APPLY_REVIEW_BUTTON_TAG).performClick()
        waitForIdle()
        onNodeWithTag(APPLY_CONFLICT_TAG).assertExists()
        onNodeWithText("Managed by helm-controller", substring = true).assertExists()
        onNodeWithTag(APPLY_LEAVE_TAG).assertExists()
        // No confirmation is offered for the conflict itself.
        onNodeWithTag(APPLY_REVIEW_TAG).assertDoesNotExist()
        applyButton().assertDoesNotExist()

        onNodeWithTag(APPLY_FORCE_TAG).performClick()
        waitForIdle()
        assertTrue(live.server.writes.dryRuns.last().force, "Force runs a dry run with force")
        onNodeWithText("Takes over these fields", substring = true).assertExists()
        applyButton().assertIsNotEnabledNow()
        onNodeWithTag(TYPED_CONFIRMATION_TAG).performTextInput("settings")
        waitForIdle()
        applyButton().performClick()
        waitForIdle()
        assertTrue(live.server.writes.sent.single().force, "the send carries force")

        // Leave: the field goes out of the text, and the next dry run passes without force.
        val again = ApplyFixtures.Live()
        again.server.store(settings, SETTINGS)
        again.server.owners[settings] = listOf(FieldManagerConflict(".data.mode", "helm-controller", "Apply"))
        again.server.leaves(LEFT, listOf(6..6))
        again.paste(SETTINGS.replace("mode: fast", "mode: slow"))
        again.viewModel.onIntent(ApplyIntent.Review)
        again.viewModel.onIntent(ApplyIntent.LeaveToOwners)
        assertEquals(LEFT, again.editor.text)
        again.server.owners.clear()
        again.viewModel.onIntent(ApplyIntent.Review)
        assertTrue(again.viewModel.state.value.step is ApplyStep.Review)
        assertTrue(again.server.writes.dryRuns.none { it.force })
    }

    /** A webhook that answers 409 is no field-manager conflict: one refusal with its name, and nothing offers Force. */
    @Test
    fun aWebhooksConflictOffersNoForce() = uiTest(compactLight) {
        val live = ApplyFixtures.Live()
        live.server.dryRunFailure = KubeFailure.AdmissionDenied(
            409,
            "admission webhook \"freeze.example.com\" denied the request: frozen",
            listOf(InvalidCause(null, "FieldManagerConflict", "frozen")),
            byWebhookOrPolicy = true,
        )
        setContent { Themed(compactLight) { live.Screen() } }
        live.paste(SETTINGS)
        waitForIdle()
        onNodeWithTag(APPLY_REVIEW_BUTTON_TAG).performClick()
        waitForIdle()

        onNodeWithTag(APPLY_OUTCOME_TAG).assertExists()
        onNodeWithText("The server refused the dry run.").assertExists()
        onNodeWithText("admission control refused it (409)", substring = true).assertExists()
        onNodeWithText("freeze.example.com", substring = true).assertExists()
        onNodeWithTag(APPLY_CONFLICT_TAG).assertDoesNotExist()
        onNodeWithTag(APPLY_FORCE_TAG).assertDoesNotExist()
        assertTrue(live.server.writes.dryRuns.none { it.force })
    }

    private fun SemanticsNodeInteraction.assertIsNotEnabledNow() {
        assertTrue(fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled))
    }

    companion object {
        val SETTINGS = ApplyReviewTest.SETTINGS

        /** [SETTINGS] after "Leave those fields to their owners" took `data.mode` out. */
        val LEFT = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
            data: {}
        """.trimIndent() + "\n"
    }
}
