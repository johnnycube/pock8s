package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What each friction hands back: a tap never confirms a hold, a short hold neither, and a typed name must match. */
@OptIn(ExperimentalTestApi::class)
class WriteConfirmationTest {
    private val confirmed = mutableListOf<Confirmation>()

    private fun test(
        friction: Friction,
        effects: CoroutineContext = EmptyCoroutineContext,
        action: String = "Delete pod",
        block: DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(
        width = 400,
        height = 900,
        effectContext = effects,
        testTimeout = 5.minutes,
    ) {
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                WriteConfirmation(TARGET, "The pod is deleted.", action, friction, onConfirm = { confirmed += it }, onCancel = {})
            }
        }
        block()
    }

    @Test
    fun aTapDoesNotConfirmAHold() = test(Friction.ConfirmSheet(holdToConfirm = true)) {
        onNodeWithContentDescription("Delete pod").performClick()
        mainClock.advanceTimeBy(2_000)
        assertEquals(emptyList(), confirmed)
    }

    @Test
    fun aHoldShorterThanASecondDoesNotConfirm() = test(Friction.ConfirmSheet(holdToConfirm = true)) {
        onNodeWithContentDescription("Delete pod").performTouchInput {
            down(center)
            advanceEventTime(600)
            up()
        }
        mainClock.advanceTimeBy(2_000)
        assertEquals(emptyList(), confirmed)
    }

    @Test
    fun aHeldSecondConfirmsOnce() = test(Friction.ConfirmSheet(holdToConfirm = true)) {
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Delete pod").performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_200)
        onNodeWithContentDescription("Delete pod").performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = true)), confirmed)
    }

    /** Review H1: the hold is timed, not animated, so an animator duration scale cannot shorten it. */
    @Test
    fun aShortPressDoesNotConfirmWithAnimationsOff() = shortPressAt(animatorScale = 0f)

    @Test
    fun aShortPressDoesNotConfirmWithFastAnimations() = shortPressAt(animatorScale = 0.5f)

    private fun shortPressAt(animatorScale: Float) = test(Friction.ConfirmSheet(holdToConfirm = true), scale(animatorScale)) {
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Delete pod").performTouchInput { down(center) }
        mainClock.advanceTimeBy(600)
        onNodeWithContentDescription("Delete pod").performTouchInput { up() }
        mainClock.advanceTimeBy(2_000)
        assertEquals(emptyList(), confirmed, "a 600 ms press at animator scale $animatorScale")
    }

    @Test
    fun aHeldSecondStillConfirmsWithAnimationsOff() = test(Friction.ConfirmSheet(holdToConfirm = true), scale(0f)) {
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Delete pod").performTouchInput { down(center) }
        mainClock.advanceTimeBy(900)
        assertEquals(emptyList(), confirmed, "not before the second is over")
        mainClock.advanceTimeBy(300)
        onNodeWithContentDescription("Delete pod").performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = true)), confirmed)
    }

    @Test
    fun aKeyboardConfirmsByHoldingEnterForASecond() = test(Friction.ConfirmSheet(holdToConfirm = true)) {
        mainClock.autoAdvance = false
        val button = onNodeWithContentDescription("Delete pod")
        button.requestFocus()
        button.performKeyInput { keyDown(Key.Enter) }
        mainClock.advanceTimeBy(500)
        button.performKeyInput { keyUp(Key.Enter) }
        mainClock.advanceTimeBy(2_000)
        assertEquals(emptyList(), confirmed, "a short Enter")

        button.performKeyInput { keyDown(Key.Spacebar) }
        mainClock.advanceTimeBy(1_200)
        button.performKeyInput { keyUp(Key.Spacebar) }
        mainClock.advanceTimeBy(500)
        assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = true)), confirmed)
    }

    @Test
    fun aKeyboardHoldEndsWhenTheFocusMovesOn() = test(Friction.ConfirmSheet(holdToConfirm = true)) {
        mainClock.autoAdvance = false
        val button = onNodeWithContentDescription("Delete pod")
        button.requestFocus()
        button.performKeyInput { keyDown(Key.Enter) }
        mainClock.advanceTimeBy(300)
        // The key up goes to the node that has the focus now, so the hold never hears it.
        onNodeWithText("Cancel").requestFocus()
        mainClock.advanceTimeBy(2_000)
        assertEquals(emptyList(), confirmed)
    }

    @Test
    fun anUnknownOutcomeOffersToCheckTheObjectAndNoRetry() = runDesktopComposeUiTest(width = 400, height = 400) {
        var checked = 0
        var dismissed = 0
        setContent {
            Pock8sTheme(ThemeVariant.DARK) { UnknownOutcomeSnackbar(TARGET, onCheck = { checked++ }, onDismiss = { dismissed++ }) }
        }
        onNodeWithText("Outcome unknown: check this object before trying again.").assertExists()
        onNodeWithText("web-1", substring = true).assertExists()
        onNodeWithText("Retry", substring = true, ignoreCase = true).assertDoesNotExist()
        onNodeWithText("Try again").assertDoesNotExist()
        onNodeWithText("Check").performClick()
        onNodeWithText("Dismiss").performClick()
        assertEquals(1 to 1, checked to dismissed)
    }

    @Test
    fun theDeleteCountdownIsAnnouncedAtTheStartAndFromThreeOn() = runDesktopComposeUiTest(width = 400, height = 300) {
        var remaining by mutableStateOf(5.seconds)
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                DelayedWriteSnackbar("Delete pod web-1", Environment.PRODUCTION, "PRD", remaining, 5.seconds, onCancel = {})
            }
        }
        val announced = mutableListOf<String>()
        for (left in listOf(5.seconds, 4.2.seconds, 3.5.seconds, 2.5.seconds, 1.5.seconds, 500.milliseconds)) {
            remaining = left
            waitForIdle()
            val node = onNode(hasContentDescription("Goes out in", substring = true)).fetchSemanticsNode()
            announced += node.config[SemanticsProperties.ContentDescription].single()
        }
        assertEquals(
            listOf("Goes out in 5 s", "Goes out in 5 s", "Goes out in 5 s", "Goes out in 3 s", "Goes out in 2 s", "Goes out in 1 s"),
            announced,
        )
    }

    @Test
    fun aScreenReaderConfirmsAHoldWithItsLongPress() = test(Friction.ConfirmSheet(holdToConfirm = true)) {
        onNodeWithContentDescription("Delete pod").performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = true)), confirmed)
    }

    @Test
    fun aSheetConfirmsWithItsOutcomeButton() = test(Friction.ConfirmSheet(holdToConfirm = false)) {
        actionButton().assertIsEnabled()
        onNodeWithText("Cancel").performClick()
        assertEquals(emptyList(), confirmed)
    }

    @Test
    fun onlyTheExactNameConfirms() = test(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web-1", false)) {
        val field = onNode(hasSetTextAction())
        field.performTextInput("Web-1")
        actionButton().assertIsNotEnabled()
        field.performTextReplacement("web-1 ")
        actionButton().assertIsNotEnabled()
        field.performTextReplacement("web-1")
        actionButton().assertIsEnabled().performClick()
        assertEquals(listOf<Confirmation>(Confirmation.Typed("web-1")), confirmed)
    }

    /** The guard refuses a blank name or container; should one reach the sheet anyway, an empty field must not confirm it. */
    @Test
    fun aBlankNameIsNeverConfirmedByAnEmptyField() {
        for (expected in listOf(Friction.TypedConfirmation.Expected.OBJECT_NAME, Friction.TypedConfirmation.Expected.CONTAINER_NAME)) {
            for (blank in listOf("", " ")) {
                test(Friction.TypedConfirmation(expected, blank, false)) {
                    actionButton().assertIsNotEnabled()
                    onNode(hasSetTextAction()).performTextReplacement(blank)
                    actionButton().assertIsNotEnabled()
                }
            }
        }
        assertEquals(emptyList(), confirmed)
    }

    /**
     * A shell on production asks for its container: the prompt says so, the name comes from the
     * cluster and is drawn as untrusted text, and only the container's exact name confirms, not the pod's.
     */
    @Test
    fun aShellIsConfirmedByItsContainersName() = test(container("api")) {
        onNodeWithText("Type the name of the container to confirm:").assertExists()
        val field = onNode(hasSetTextAction())
        field.performTextInput("web-1")
        actionButton().assertIsNotEnabled()
        field.performTextReplacement("ap")
        actionButton().assertIsNotEnabled()
        field.performTextReplacement("api")
        actionButton().assertIsEnabled().performClick()
        assertEquals(listOf<Confirmation>(Confirmation.Typed("api")), confirmed)
    }

    @Test
    fun aContainerNameWithHiddenCharactersShowsThemAsCodePoints() =
        test(container("ap\u202Ei")) {
            onAllNodes(hasText("ap‹U+202E›i"), useUnmergedTree = true).assertCountEquals(1)
            onAllNodes(hasText("\u202E", substring = true), useUnmergedTree = true).assertCountEquals(0)
        }

    /**
     * The outcome may carry a name of the cluster. A right-to-left override or an invisible character in it shows as its
     * code point on the hold button and in what a screen reader hears, never applied.
     */
    @Test
    fun theHoldButtonShowsAndSpeaksHiddenCharactersAsCodePoints() = test(Friction.ConfirmSheet(holdToConfirm = true), action = TRICKY) {
        val button = onNodeWithContentDescription(TRICKY_SHOWN)
        assertEquals(TRICKY_SHOWN, button.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        // The sheet's title and the button's label.
        onAllNodes(hasText(TRICKY_SHOWN), useUnmergedTree = true).assertCountEquals(2)
        onAllNodes(hasText("\u202E", substring = true), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasContentDescription("\u202E", substring = true), useUnmergedTree = true).assertCountEquals(0)
        button.performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = true)), confirmed)
    }

    @Test
    fun theOutcomeButtonShowsHiddenCharactersAsCodePoints() = test(Friction.ConfirmSheet(holdToConfirm = false), action = TRICKY) {
        onNode(hasText(TRICKY_SHOWN) and hasClickAction()).assertIsEnabled()
        onAllNodes(hasText("\u202E", substring = true), useUnmergedTree = true).assertCountEquals(0)
    }

    private fun container(name: String) = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, name, true)

    private fun DesktopComposeUiTest.actionButton() = onNode(hasText("Delete pod") and hasClickAction())

    private fun scale(factor: Float): CoroutineContext = object : MotionDurationScale {
        override val scaleFactor: Float = factor
    }

    /** A tap is the answer only where the guard asks for no sheet; every stronger friction still needs the sheet. */
    @Test
    fun onlyAFrictionWithoutASheetIsConfirmedByTheTapThatStartedIt() {
        assertEquals(Confirmation.Implicit(), confirmationWithoutSheet(Friction.None))
        assertEquals(Confirmation.Implicit(), confirmationWithoutSheet(Friction.UndoSnackbar))
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web-1", false)
        listOf(
            Friction.ConfirmSheet(holdToConfirm = false),
            Friction.ConfirmSheet(holdToConfirm = true),
            Friction.DiffConfirm(holdToConfirm = false),
            typed,
        )
            .forEach { assertEquals(null, confirmationWithoutSheet(it), it.toString()) }
    }

    private companion object {
        val TARGET = WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "shop", "Pod", listOf("web-1"))

        /** Reads "Delete pod exe.txt" when the override is applied; the pod is named `txt.exe` plus a zero width space. */
        const val TRICKY = "Delete pod \u202Etxt.exe\u200B"
        const val TRICKY_SHOWN = "Delete pod ‹U+202E›txt.exe‹U+200B›"
    }
}
