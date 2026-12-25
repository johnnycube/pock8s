package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.DryRunReceipt
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.domain.usecase.edit.EditPreview
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The diff confirmation of an edit: it hands the dry run's receipt back inside the confirmation the guard asks for,
 * held on production, typed at T3, and nothing for a friction an edit never has.
 */
@OptIn(ExperimentalTestApi::class)
class DiffConfirmationTest {
    private val confirmed = mutableListOf<Confirmation>()
    private val receipt = Receipts.one()
    private val privacy = MarkingKeyboardPrivacy()

    private fun test(
        friction: Friction,
        lines: Int = 1,
        cancelLabel: String? = null,
        block: androidx.compose.ui.test.DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 400, height = 900, testTimeout = 5.minutes) {
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                privacy.Provide {
                    DiffConfirmation(
                        TARGET,
                        "Save config map",
                        friction,
                        receipt,
                        onConfirm = { confirmed += it },
                        onCancel = {},
                        cancelLabel = cancelLabel,
                    ) {
                        Text("data.mode: on -> off")
                        repeat(lines - 1) { Text("data.line$it: same") }
                    }
                }
            }
        }
        block()
    }

    /** A long diff scrolls under the buttons: Save and the typed name stay on screen. */
    @Test
    fun theButtonsStayInReachBelowALongDiff() =
        test(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "settings", false), lines = 200) {
            onNodeWithText("data.line198: same").assertIsNotDisplayed()
            onNode(hasText("Save config map") and hasClickAction()).assertIsDisplayed()
            onNode(hasSetTextAction()).assertIsDisplayed()
            onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG).performScrollToNode(hasText("data.line198: same"))
            onNodeWithText("data.line198: same").assertIsDisplayed()
            onNode(hasText("Save config map") and hasClickAction()).assertIsDisplayed()
        }

    /**
     * On a phone held sideways at 1.5 times the font (640 by 360), the typed name and the buttons would leave the diff a
     * sliver: the whole confirmation scrolls as one, the diff first, and the name typed there confirms.
     */
    @Test
    fun whereTheFooterWouldTakeMostOfTheHeightEverythingScrollsAsOne() = runDesktopComposeUiTest(width = 640, height = 360) {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                Pock8sTheme(ThemeVariant.DARK) {
                    DiffConfirmation(
                        TARGET,
                        "Save config map",
                        Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "settings", false),
                        receipt,
                        onConfirm = { confirmed += it },
                        onCancel = {},
                    ) {
                        repeat(30) { Text("data.line$it: same") }
                    }
                }
            }
        }
        val body = onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG)
        assertTrue(body.fetchSemanticsNode().boundsInRoot.height >= 0.9f * 360 * density.density, "the diff scrolls in the whole height")
        val diff = onNodeWithText("data.line0: same").fetchSemanticsNode().boundsInRoot
        val field = onNode(hasSetTextAction())
        assertTrue(diff.top < field.fetchSemanticsNode().positionInRoot.y, "the diff first")
        body.performScrollToNode(hasText("Save config map") and hasClickAction())
        field.performTextInput("settings")
        onNode(hasText("Save config map") and hasClickAction()).assertIsEnabled().performClick()
        assertEquals("settings", (confirmed.single() as Confirmation.Typed).text)
    }

    /** The keyboard coming up shrinks the height until the review scrolls as one: the name typed so far stays, focused. */
    @Test
    fun theTypedNameSurvivesTheSwitchToOneScroll() = runDesktopComposeUiTest(width = 640, height = 800) {
        var height by mutableStateOf(800.dp)
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                Box(Modifier.height(height)) {
                    DiffConfirmation(
                        TARGET,
                        "Save config map",
                        Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "settings", false),
                        receipt,
                        onConfirm = { confirmed += it },
                        onCancel = {},
                    ) {
                        repeat(30) { Text("data.line$it: same") }
                    }
                }
            }
        }
        val pinnedBody = onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG).fetchSemanticsNode().boundsInRoot.height
        onNode(hasSetTextAction()).performTextInput("sett")
        height = 260.dp
        waitForIdle()
        assertTrue(onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG).fetchSemanticsNode().boundsInRoot.height < pinnedBody, "one scroll now")
        onNode(hasSetTextAction()).assertTextEquals("Confirmation", "sett", includeEditableText = true).assertIsFocused()
        onNode(hasSetTextAction()).performTextInput("ings")
        onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG).performScrollToNode(hasText("Save config map") and hasClickAction())
        onNode(hasText("Save config map") and hasClickAction()).assertIsEnabled().performClick()
        assertEquals("settings", (confirmed.single() as Confirmation.Typed).text)
    }

    /**
     * The held button inside the one scroll (a phone held sideways at twice the font): a finger that begins a scroll on it
     * confirms nothing however long it held, and a plain hold of a second confirms with the receipt.
     */
    @Test
    fun inTheOneScrollAFingerThatScrollsOnTheHeldButtonDoesNotConfirm() = runDesktopComposeUiTest(width = 640, height = 300) {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                Pock8sTheme(ThemeVariant.DARK) {
                    DiffConfirmation(
                        TARGET,
                        "Save config map",
                        Friction.DiffConfirm(holdToConfirm = true),
                        receipt,
                        onConfirm = { confirmed += it },
                        onCancel = {},
                    ) {
                        repeat(30) { Text("data.line$it: same") }
                    }
                }
            }
        }
        val body = onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG)
        assertTrue(body.fetchSemanticsNode().boundsInRoot.height >= 0.9f * 300 * density.density, "one scroll")
        body.performScrollToNode(hasContentDescription("Save config map"))
        mainClock.autoAdvance = false
        val button = onNodeWithContentDescription("Save config map")
        val before = button.fetchSemanticsNode().positionInRoot.y
        button.performTouchInput { down(topCenter + Offset(0f, 2f)) }
        mainClock.advanceTimeBy(1_500)
        button.performTouchInput { repeat(4) { moveBy(Offset(0f, 10f)) } }
        mainClock.advanceTimeBy(100)
        assertTrue(button.fetchSemanticsNode().positionInRoot.y > before, "the finger scrolled")
        button.performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertTrue(confirmed.isEmpty(), "a scroll begun on the button")

        mainClock.autoAdvance = true
        body.performScrollToNode(hasContentDescription("Save config map"))
        mainClock.autoAdvance = false
        button.performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_200)
        button.performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertSame(receipt, (confirmed.single() as Confirmation.DiffAccepted).receipt)
    }

    /** At the usual font on the same phone the buttons stay pinned below the diff. */
    @Test
    fun whereTheFooterLeavesTheDiffRoomItStaysPinned() = runDesktopComposeUiTest(width = 640, height = 360) {
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                DiffConfirmation(TARGET, "Save config map", Friction.DiffConfirm(holdToConfirm = false), receipt, { confirmed += it }, {}) {
                    repeat(30) { Text("data.line$it: same") }
                }
            }
        }
        onNode(hasText("Save config map") and hasClickAction()).assertIsDisplayed()
        onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG).performScrollToNode(hasText("data.line29: same"))
        onNode(hasText("Save config map") and hasClickAction()).assertIsDisplayed()
    }

    /** The edit screen names what cancelling does: it goes back to the draft. */
    @Test
    fun theCancelButtonCarriesTheCallersLabel() =
        test(Friction.DiffConfirm(holdToConfirm = false), cancelLabel = "Back to editing") {
            onNode(hasText("Back to editing") and hasClickAction()).assertExists()
            assertEquals(0, onAllNodes(hasText("Cancel")).fetchSemanticsNodes().size)
        }

    @Test
    fun theDiffIsShownAndItsReceiptConfirms() = test(Friction.DiffConfirm(holdToConfirm = false)) {
        onNodeWithText("data.mode: on -> off").assertExists()
        onNode(hasText("Save config map") and hasClickAction()).performClick()
        val accepted = confirmed.single() as Confirmation.DiffAccepted
        assertSame(receipt, accepted.receipt)
        assertEquals(false, accepted.held)
    }

    @Test
    fun onProductionTheDiffIsHeldForASecond() = test(Friction.DiffConfirm(holdToConfirm = true)) {
        onNodeWithContentDescription("Save config map").performClick()
        mainClock.advanceTimeBy(2_000)
        assertTrue(confirmed.isEmpty(), "a tap does not confirm a hold")
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Save config map").performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_200)
        onNodeWithContentDescription("Save config map").performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        val accepted = confirmed.single() as Confirmation.DiffAccepted
        assertSame(receipt, accepted.receipt)
        assertTrue(accepted.held)
    }

    @Test
    fun atT3TheExactNameIsTypedAndCarriesTheReceipt() =
        test(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "settings", false)) {
            val field = onNode(hasSetTextAction())
            val button = onNode(hasText("Save config map") and hasClickAction())
            field.performTextInput("Settings")
            button.assertIsNotEnabled()
            field.performTextReplacement("settings")
            button.assertIsEnabled().performClick()
            val typed = confirmed.single() as Confirmation.Typed
            assertEquals("settings", typed.text)
            assertSame(receipt, typed.receipt)
        }

    /** The cluster's settings ask for the text in place of the hold: the guard still gets the receipt of the dry run. */
    @Test
    fun aHoldAskedByTextIsTypedAndCarriesTheReceipt() = test(TYPED_HOLD) {
        onNodeWithText("Hold", substring = true).assertDoesNotExist()
        val button = onNode(hasText("Save config map") and hasClickAction())
        button.assertIsNotEnabled()
        onNode(hasSetTextAction()).performTextInput("settings")
        mainClock.advanceTimeBy(1_000)
        button.assertIsEnabled().performClick()
        val typed = confirmed.single() as Confirmation.Typed
        assertEquals("settings", typed.text)
        assertSame(receipt, typed.receipt)
    }

    @Test
    fun aTextOnADiffWithoutAHoldIsIgnored() = test(TYPED_HOLD.copy(holdToConfirm = false)) {
        onNode(hasSetTextAction()).assertDoesNotExist()
        onNode(hasText("Save config map") and hasClickAction()).performClick()
        assertTrue(confirmed.single() is Confirmation.DiffAccepted)
    }

    @Test
    fun typedHoldScreenshots() = ScreenshotMatrix.capture("diff-confirmation-typed-hold", height = 560) { TypedHold() }

    @Test
    fun typedHoldLargeFont() = ScreenshotMatrix.captureLargeFont("diff-confirmation-typed-hold", height = 1300) { TypedHold() }

    @Composable
    private fun TypedHold() = DiffConfirmation(
        TARGET.copy(clusterCode = "PRD", clusterName = "prod-eu-1", environment = Environment.PRODUCTION),
        "Save config map",
        TYPED_HOLD,
        receipt,
        onConfirm = {},
        onCancel = {},
        modifier = Modifier.widthIn(max = 560.dp),
    ) { Text("data.mode: on -> off") }

    /** The name typed may be a Secret's: its field asks the platform's keyboard for privacy. */
    @Test
    fun theTypedNameIsAPrivateField() =
        test(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "settings", false)) {
            onNode(hasTestTag(TYPED_CONFIRMATION_TAG) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG)))
                .assertExists()
            assertEquals(1, privacy.wrapped)
        }

    @Test
    fun aFrictionAnEditNeverHasOffersCancelOnly() = test(Friction.ConfirmSheet(holdToConfirm = false)) {
        assertEquals(0, onAllNodes(hasText("Save config map") and hasClickAction()).fetchSemanticsNodes().size)
        onNodeWithText("Cancel").performClick()
        assertTrue(confirmed.isEmpty())
    }

    @Test
    fun screenshots() = ScreenshotMatrix.capture("diff-confirmation", height = 900) {
        Column(Modifier.widthIn(max = 560.dp)) {
            DiffConfirmation(
                TARGET,
                "Save config map",
                Friction.DiffConfirm(holdToConfirm = false),
                receipt,
                onConfirm = {},
                onCancel = {},
            ) {
                Text("data.mode: on -> off")
            }
            DiffConfirmation(
                TARGET.copy(clusterCode = "PRD", clusterName = "prod-eu-1", environment = Environment.PRODUCTION),
                "Save config map",
                Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "settings", true),
                receipt,
                onConfirm = {},
                onCancel = {},
                consequence = "You keep your value over a change someone else made: type the name to overwrite it.",
                destructive = true,
            ) { Text("data.mode: on -> off") }
        }
    }

    private companion object {
        val TYPED_HOLD = Friction.DiffConfirm(
            holdToConfirm = true,
            typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "settings", true),
        )
        val TARGET = WriteTarget("LAB", "homelab", Environment.LAB, "shop", "ConfigMap", listOf("settings"))
    }
}

/** A real receipt: the guard of [EditRig] gives it for an accepted dry run of an edit of a config map. */
internal object Receipts {
    fun one(): DryRunReceipt = runBlocking {
        val rig = EditRig()
        val ref = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")
        val content = FieldNode.Fields(listOf(Field("kind", FieldNode.Text("ConfigMap"))))
        val base = rig.authority.edits.base(ref, "v1", "uid-1", "7", "kind: ConfigMap\n", content)
        val edited = FieldNode.Fields(content.entries + Field("data", FieldNode.Fields(listOf(Field("mode", FieldNode.Text("off"))))))
        val edit = rig.authority.edits.prepared(base, """{"kind":"ConfigMap","data":{"mode":"off"}}""", edited)
        (rig.previewEdit(rig.lab.profile.id, edit) as EditPreview.Ready).receipt
    }
}
