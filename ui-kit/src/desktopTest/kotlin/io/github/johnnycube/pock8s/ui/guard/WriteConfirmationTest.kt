package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.TextRoom
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What each friction hands back; a typed name must match. How a hold confirms is [HoldToConfirmTest]'s. */
@OptIn(ExperimentalTestApi::class)
class WriteConfirmationTest {
    private val confirmed = mutableListOf<Confirmation>()

    private fun test(
        friction: Friction,
        action: String = "Delete pod",
        block: DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(
        width = 400,
        height = 900,
        testTimeout = 5.minutes,
    ) {
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                WriteConfirmation(TARGET, "The pod is deleted.", action, friction, onConfirm = { confirmed += it }, onCancel = {})
            }
        }
        block()
    }

    private val name = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web-1", true)

    /** The cluster's settings ask for the text in place of the hold. */
    @Test
    fun aHoldAskedByTextShowsNoHoldButtonAndConfirmsOnlyWithTheExactText() =
        test(Friction.ConfirmSheet(holdToConfirm = true, typed = name)) {
            onNodeWithText("Hold", substring = true).assertDoesNotExist()
            val button = onNode(hasText("Delete pod") and hasClickAction())
            button.assertIsNotEnabled()
            val field = onNode(hasSetTextAction())
            for (wrong in listOf("web", "Web-1", "web-1 ")) {
                field.performTextReplacement(wrong)
                button.assertIsNotEnabled()
            }
            field.performTextReplacement("web-1")
            mainClock.advanceTimeBy(1_000)
            button.assertIsEnabled().performClick()
            assertEquals(listOf<Confirmation>(Confirmation.Typed("web-1")), confirmed)
        }

    /** The guard takes no text for a sheet that is only pressed, so none is asked. */
    @Test
    fun aTextOnASheetWithoutAHoldIsIgnored() = test(Friction.ConfirmSheet(holdToConfirm = false, typed = name)) {
        onNode(hasSetTextAction()).assertDoesNotExist()
        onNode(hasText("Delete pod") and hasClickAction()).performClick()
        assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = false)), confirmed)
    }

    /** A pack's action confirms only once the server accepted its dry run, held or typed. */
    @Test
    fun theTypedHoldKeepsItsButtonOffUntilTheDryRunOfAPackActionIsAccepted() = runDesktopComposeUiTest(width = 400, height = 900) {
        var accepted by mutableStateOf(false)
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                WriteConfirmation(
                    TARGET,
                    "The pod is deleted.",
                    "Delete pod",
                    Friction.ConfirmSheet(holdToConfirm = true, typed = name),
                    onConfirm = { confirmed += it },
                    onCancel = {},
                    // Only a text typed at T3 waits for this one.
                    typingOpen = false,
                    confirmOpen = accepted,
                )
            }
        }
        onNodeWithTag(TYPED_CONFIRMATION_TAG).assertIsNotEnabled()
        onNode(hasText("Delete pod") and hasClickAction()).assertIsNotEnabled()
        accepted = true
        onNodeWithTag(TYPED_CONFIRMATION_TAG).assertIsEnabled().performTextInput("web-1")
        mainClock.advanceTimeBy(1_000)
        onNode(hasText("Delete pod") and hasClickAction()).performClick()
        assertEquals(listOf<Confirmation>(Confirmation.Typed("web-1")), confirmed)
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

    /** The start names the object. The stop says the seconds left each time it is read, and speaks by itself only at the end. */
    @Test
    fun theDeleteCountdownIsAnnouncedAtTheStartAndFromThreeOn() = runDesktopComposeUiTest(width = 400, height = 300) {
        var remaining by mutableStateOf(5.seconds)
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                DelayedWriteSnackbar("Delete pod web-1", Environment.PRODUCTION, "PRD", remaining, 5.seconds, onCancel = {})
            }
        }
        waitForIdle()
        onNodeWithTag(ANNOUNCEMENT_TAG).assertContentDescriptionEquals("Delete pod web-1. Goes out in 5 s.")
        val announced = mutableListOf<String>()
        val live = mutableListOf<Boolean>()
        for (left in listOf(5.seconds, 4.2.seconds, 3.5.seconds, 2.5.seconds, 1.5.seconds, 500.milliseconds)) {
            remaining = left
            waitForIdle()
            val stop = hasContentDescription("Goes out in", substring = true) and !hasTestTag(ANNOUNCEMENT_TAG)
            val node = onNode(stop).fetchSemanticsNode()
            announced += node.config[SemanticsProperties.ContentDescription].single()
            live += SemanticsProperties.LiveRegion in node.config
        }
        assertEquals(
            listOf("Goes out in 5 s", "Goes out in 5 s", "Goes out in 4 s", "Goes out in 3 s", "Goes out in 2 s", "Goes out in 1 s"),
            announced,
        )
        assertEquals(listOf(false, false, false, true, true, true), live)
    }

    /**
     * The name of what a write acts on is drawn whole in the box of the target and told there, where it fits beside its kind
     * and where it wraps below it: an earlier layout left it out where it did, which no other test saw as the sheet shows the
     * name again where it is typed. That one did so on Android only: `TargetNameTest` in `app-android` has
     * the same names there.
     */
    @Test
    fun theNameInTheTargetBoxIsWholeAtEveryWidth() {
        val missing = mutableListOf<String>()
        val sheets = mapOf<String, @Composable (WriteTarget) -> Unit>(
            "hold" to { WriteConfirmation(it, "The pod is deleted.", "Delete pod", Friction.ConfirmSheet(true), {}, {}) },
            "typed" to {
                val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, it.names.single(), true)
                WriteConfirmation(it, "The pod is deleted.", "Delete pod", typed, {}, {})
            },
            "read-only" to { ReadOnlyNotice(it, 10, {}, {}) },
            "unknown" to { UnknownOutcomeSnackbar(it, onCheck = {}, onDismiss = {}) },
        )
        for (width in listOf(320, 360, 411)) {
            for (scale in listOf(1f, 1.3f, 2f)) {
                var target by mutableStateOf(TARGET)
                var sheet by mutableStateOf("hold")
                runDesktopComposeUiTest(width = width, height = 2_000, testTimeout = 5.minutes) {
                    setContent {
                        CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                            Pock8sTheme(ThemeVariant.DARK) { sheets.getValue(sheet)(target) }
                        }
                    }
                    for ((shown, kind) in sheets.keys.flatMap { listOf(it to "Pod", it to "Deployment") }) {
                        for (name in LONG_NAMES) {
                            sheet = shown
                            target = WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "w3-shop", kind, listOf(name))
                            waitForIdle()
                            val box = onNode(hasText("PRD") and hasText(kind)).fetchSemanticsNode()
                            val at = "$shown, $kind, $name, $width dp, font $scale"
                            if (box.config[SemanticsProperties.Text].none { it.text == name }) missing += "not told: $at"
                            val drawn = onAllNodes(hasText(name), useUnmergedTree = true).fetchSemanticsNodes()
                                .filter { it.positionInRoot.y >= box.positionInRoot.y && it.positionInRoot.y < box.boundsInRoot.bottom }
                            val whole = drawn.any {
                                it.size.width > 0 && it.size.height > 0 && it.boundsInRoot.height >= it.size.height &&
                                    it.boundsInRoot.width >= it.size.width &&
                                    it.boundsInRoot.bottom <= box.boundsInRoot.bottom
                            }
                            if (!whole) missing += "not drawn whole: $at"
                        }
                    }
                }
            }
        }
        assertEquals(emptyList(), missing)
    }

    /** One stop for a screen reader: nothing that is drawn in the hold button is told beside it. */
    @Test
    fun theHoldButtonIsOneStop() = test(Friction.ConfirmSheet(holdToConfirm = true)) {
        val button = onNodeWithContentDescription("Delete pod").fetchSemanticsNode()
        assertTrue(button.config.isMergingSemanticsOfDescendants)
        assertEquals(listOf("Delete pod"), button.config[SemanticsProperties.ContentDescription])
        // The merged tree, as in the other one a test sees what is cleared.
        assertEquals(null, button.config.getOrNull(SemanticsProperties.Text))
        assertEquals(emptyList(), button.children.map { it.config })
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
     * A shell on production asks for its container: the prompt says so, the name comes from the cluster and is drawn as
     * untrusted text, and only the container's exact name confirms, not the pod's.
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
        // The sheet's title; the button's own words are its description.
        onAllNodes(hasText(TRICKY_SHOWN)).assertCountEquals(1)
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

    /** The name to type is read from the screen, so all of it stands there, however long it is and however large the font. */
    @Test
    fun theNameToTypeIsNeverCut() {
        val longest = "prometheus-kube-prometheus-stack-prometheus-node-exporter.".repeat(5).take(253)
        val room = TextRoom(2f) { Pock8sTheme.type.mono }
        for (name in listOf("prometheus-kube-prometheus-stack-prometheus-0", longest)) {
            ScreenshotMatrix.renderWindow(320, 1600, fontScale = 2f, content = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    WriteConfirmation(
                        TARGET.copy(names = listOf(name)),
                        "The pod is deleted.",
                        "Delete pod",
                        Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, name, false),
                        onConfirm = {},
                        onCancel = {},
                    )
                }
            }) { room.assertWhole(this, name) }
        }
    }

    @Test
    fun theNamesOfSeveralObjectsAreNeverCut() {
        val room = TextRoom(2f) { Pock8sTheme.type.monoSmall }
        val names = listOf("a", "b").map { "ingress-nginx-controller-admission-$it-7d9f8c6b5-m3n4p" }
        ScreenshotMatrix.renderWindow(320, 1600, fontScale = 2f, content = {
            WriteTargetHeader(TARGET.copy(names = names))
        }) { names.forEach { room.assertWhole(this, it) } }
    }

    private fun container(name: String) = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, name, true)

    private fun DesktopComposeUiTest.actionButton() = onNode(hasText("Delete pod") and hasClickAction())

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

        /** From one that stands beside its kind to one that wraps within itself. */
        val LONG_NAMES = listOf(
            "checkout-payment-reconciliation-worker-7d94db84f4-gr6xr",
            // Without a place to break it, as Android takes a name with hyphens too when it asks for its shortest width.
            "checkoutpaymentreconciliationworkerofthenorthernregion",
        ).flatMap { name -> (12..name.length step 2).map { name.take(it) } }

        /** Reads "Delete pod exe.txt" when the override is applied; the pod is named `txt.exe` plus a zero width space. */
        const val TRICKY = "Delete pod \u202Etxt.exe\u200B"
        const val TRICKY_SHOWN = "Delete pod ‹U+202E›txt.exe‹U+200B›"
    }

    /** The typed confirmation in a scrolling screen above [keyboard], in a window the test turns as it likes. */
    private fun DesktopComposeUiTest.typedIn(window: () -> DpSize, keyboard: () -> Dp) = setContent {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize: IntSize
                get() = with(density) { window().let { IntSize(it.width.roundToPx(), it.height.roundToPx()) } }
        }
        CompositionLocalProvider(LocalWindowInfo provides info) {
            Pock8sTheme(ThemeVariant.DARK) {
                Column(Modifier.size(window()).padding(bottom = keyboard()).verticalScroll(rememberScrollState())) {
                    Spacer(Modifier.height(200.dp))
                    val friction = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web-1", false)
                    WriteConfirmation(
                        TARGET,
                        "The pod is deleted.",
                        "Delete pod",
                        friction,
                        onConfirm = { confirmed += it },
                        onCancel = {},
                        keyboard = WindowInsets(bottom = keyboard()),
                    )
                }
            }
        }
    }

    /** Runs [change] with the name typed in full: in no frame is the button enabled within the interval after a move. */
    private fun DesktopComposeUiTest.neverMovesUnderATap(change: () -> Unit) {
        fun place() = actionButton().fetchSemanticsNode().positionInRoot
        actionButton().assertIsEnabled()
        mainClock.autoAdvance = false
        var last = place()
        var moved: Long? = null
        change()
        repeat(150) { frame ->
            mainClock.advanceTimeByFrame()
            val now = place()
            if (now != last) moved = mainClock.currentTime
            last = now
            val enabled = SemanticsProperties.Disabled !in actionButton().fetchSemanticsNode().config
            val since = moved?.let { mainClock.currentTime - it }
            assertFalse(enabled && since != null && since < 400, "frame $frame: enabled $since ms after it moved")
        }
        assertNotNull(moved, "the button moved")
        actionButton().assertIsEnabled()
        mainClock.autoAdvance = true
    }

    /** Decided before anything is typed, so the keyboard does not put the button where the field was. */
    @Test
    fun inALowWindowTheButtonStandsBesideTheFieldFromTheStart() =
        runDesktopComposeUiTest(width = 915, height = 412, testTimeout = 5.minutes) {
            var keyboard by mutableStateOf(0.dp)
            typedIn({ DpSize(915.dp, 412.dp) }) { keyboard }
            fun besideTheField(): Offset =
                actionButton().fetchSemanticsNode().positionInRoot - onNode(hasSetTextAction()).fetchSemanticsNode().positionInRoot
            val before = besideTheField()
            assertTrue(before.x > 0 && before.y < 40 * density.density, "$before")
            onNode(hasSetTextAction()).requestFocus()
            keyboard = 240.dp
            waitForIdle()
            onNode(hasSetTextAction()).performTextInput("web-1")
            waitForIdle()
            assertEquals(before, besideTheField())
        }

    /** The name is typed in full, then the keyboard opens again and leaves less room than before. */
    @Test
    fun aButtonTheKeyboardMovedTakesNoTapAtFirst() = runDesktopComposeUiTest(width = 412, height = 860, testTimeout = 5.minutes) {
        var keyboard by mutableStateOf(0.dp)
        typedIn({ DpSize(412.dp, 860.dp) }) { keyboard }
        onNode(hasSetTextAction()).performTextInput("web-1")
        waitForIdle()
        neverMovesUnderATap { keyboard = 760.dp }
    }

    /** The same where the phone is turned. */
    @Test
    fun aButtonTheTurnedPhoneMovedTakesNoTapAtFirst() = runDesktopComposeUiTest(width = 915, height = 915, testTimeout = 5.minutes) {
        var window by mutableStateOf(DpSize(412.dp, 915.dp))
        typedIn({ window }) { 0.dp }
        onNode(hasSetTextAction()).performTextInput("web-1")
        waitForIdle()
        neverMovesUnderATap { window = DpSize(915.dp, 412.dp) }
    }

    /** Android makes the screen anew when the phone turns; the name comes back typed. */
    @Test
    fun aButtonThatComesBackWithItsNameTakesNoTapAtFirst() = runDesktopComposeUiTest(width = 412, height = 860, testTimeout = 5.minutes) {
        val restoration = RecreationTester(this)
        val friction = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web-1", false)
        restoration.setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                WriteConfirmation(TARGET, "The pod is deleted.", "Delete pod", friction, onConfirm = {}, onCancel = {})
            }
        }
        onNode(hasSetTextAction()).performTextInput("web-1")
        waitForIdle()
        restoration.recreate()
        actionButton().assertIsNotEnabled()
        mainClock.advanceTimeBy(600)
        actionButton().assertIsEnabled()
    }
}
