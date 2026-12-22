package io.github.johnnycube.pock8s.ui.action

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.ui.guard.CALL_BLOCK_TAG
import io.github.johnnycube.pock8s.ui.guard.CALL_BODY_TAG
import io.github.johnnycube.pock8s.ui.guard.TYPED_CONFIRMATION_TAG
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The confirmation of a pack's action (0.5 step A4b): its Call block shows exactly the call made from the request, the
 * body byte for byte; the button and the name's field stay closed until the server accepted the dry run.
 */
@OptIn(ExperimentalTestApi::class)
class PackConfirmationTest {
    private val events = mutableListOf<PackEvent>()

    private fun test(step: PackStep.Confirm, block: androidx.compose.ui.test.DesktopComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 420, height = 1400, testTimeout = 5.minutes) {
            setContent { Pock8sTheme(ThemeVariant.DARK) { PackConfirmation(step) { events += it } } }
            block()
        }

    private fun text(tag: String, root: androidx.compose.ui.test.DesktopComposeUiTest) =
        root.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.joinToString("") { it.text }

    @Test
    fun theCallBlockShowsExactlyTheBytesOfTheCall() = test(PackSamples.suspendAccepted()) {
        assertEquals(PackSamples.SUSPEND_BODY, text(CALL_BODY_TAG, this))
        assertEquals(PackSamples.suspendCall.body, text(CALL_BODY_TAG, this))
        val block = onNodeWithTag(CALL_BLOCK_TAG).fetchSemanticsNode()
        val all = mutableListOf<String>()
        fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { all += it.text }
            node.children.forEach(::walk)
        }
        walk(block)
        // Verb, kind with its group, object, namespace, content type: each as the request has it.
        for (line in listOf("PATCH", "Kustomization.kustomize.toolkit.fluxcd.io", "web", "shop", "application/merge-patch+json")) {
            assertTrue(line in all, "$line in $all")
        }
    }

    /** A body with bidi and zero-width characters shows each as a visible marker, in place; nothing is hidden or reordered. */
    @Test
    fun invisibleCharactersInTheBodyShowAsMarkers() = test(
        withBody("{\"spec\":{\"note\":\"a\u202Eb\u200Bc\u2066d\"},\"metadata\":{\"uid\":\"u\"}}"),
    ) {
        assertEquals(
            """{"spec":{"note":"a‹U+202E›b‹U+200B›c‹U+2066›d"},"metadata":{"uid":"u"}}""",
            text(CALL_BODY_TAG, this),
        )
    }

    /** A body as long as a call may have is drawn whole: every character, nothing cut, no count of what was left out. */
    @Test
    fun aBodyAtTheBoundIsShownWhole() {
        val head = "{\"p\":\""
        val tail = "\",\"metadata\":{\"uid\":\"u\"}}"
        val body = head + "x".repeat(CallPreview.MAX_BODY_LENGTH - head.length - tail.length) + tail
        assertEquals(CallPreview.MAX_BODY_LENGTH, body.length)
        test(withBody(body)) { assertEquals(body, text(CALL_BODY_TAG, this)) }
    }

    private fun withBody(body: String) = PackSamples.suspendAccepted().copy(
        call = CallPreview.of(
            ActionRequest(ActionVerb.PATCH, PackSamples.kustomization, "shop", listOf("web"), patchType = PatchType.MERGE, body = body),
        ),
    )

    @Test
    fun aCreateShowsItsTargetAndNoPatchType() = test(PackSamples.backupAccepted()) {
        assertEquals(PackSamples.BACKUP_BODY, text(CALL_BODY_TAG, this))
    }

    @Test
    fun nothingConfirmsBeforeTheDryRunWasAccepted() = test(PackSamples.suspendRunning()) {
        onNode(hasClickAction() and hasText("Suspend")).assertIsNotEnabled()
        // The call is there already: the user reads it while the server answers.
        assertEquals(PackSamples.SUSPEND_BODY, text(CALL_BODY_TAG, this))
        onNode(hasTestTag(PACK_WAITS_TAG)).assertExists()
        assertTrue(events.isEmpty())
    }

    @Test
    fun afterTheDryRunTheNameConfirms() = test(PackSamples.pauseAccepted()) {
        val button = onNode(hasClickAction() and hasText("Pause"))
        button.assertIsNotEnabled()
        onNodeWithTag(TYPED_CONFIRMATION_TAG).assertIsEnabled().performTextInput("gadget")
        button.assertIsEnabled().performClick()
        val confirmed = (events.single() as PackEvent.Confirmed).confirmation
        assertEquals("gadget", (confirmed as Confirmation.Typed).text)
    }

    /** Flux's suspend at its reviewed T2 (step A5b): no name to type; off production the sheet's button confirms. */
    @Test
    fun aFluxActionAtT2ConfirmsOnTheSheet() = test(PackSamples.suspendAccepted()) {
        onNodeWithTag(TYPED_CONFIRMATION_TAG).assertDoesNotExist()
        onNode(hasClickAction() and hasText("Suspend")).assertIsEnabled().performClick()
        assertEquals(Confirmation.Sheet(held = false), (events.single() as PackEvent.Confirmed).confirmation)
    }

    @Test
    fun aStaleDryRunSaysWhyAndOffersItAgain() = test(PackSamples.suspendAccepted().copy(dryRun = PackDryRun.Stale, friction = null)) {
        onNode(hasText("locked or went to the background", substring = true)).assertExists()
        onNode(hasClickAction() and hasText("Suspend")).assertIsNotEnabled()
        onNode(hasClickAction() and hasText("Dry run again")).performClick()
        assertEquals(listOf<PackEvent>(PackEvent.DryRunAgain), events)
    }

    @Test
    fun aRefusalIsSaidInWords() = runDesktopComposeUiTest(width = 420, height = 900, testTimeout = 5.minutes) {
        val refused = PackNotice.Refused(PackSamples.web, "Suspend", PlanRefusal.NOT_THIS_OBJECT)
        setContent { Pock8sTheme(ThemeVariant.DARK) { PackActionHost(PackActionState(notice = refused), LayoutClass.COMPACT, {}) } }
        onNode(
            hasText("Suspend is not offered: The call would act on another object than this one. Nothing was sent.", substring = true),
        ).assertExists()
    }
}
