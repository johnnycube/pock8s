package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * The hold to confirm is judged at its release, by the times the platform stamped on the press and on the release (spec,
 * "Production guard rails"): a release at 0.92 s of a one second hold that reaches a busy app late confirms nothing, and
 * neither does a hold that is never let go, a canceled release, a repeat, a lost focus, a second finger or another question.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class HoldToConfirmTest {
    private val confirmed = mutableListOf<Confirmation>()

    /** The platform's time of the next key event, from the test clock's time when it is handled; a desktop event has none. */
    private var stamp: (now: Long) -> Long? = { it }
    private var repeat = false
    private var canceled = false

    /** When the press of the next key event began, on the test clock; null for a platform that does not say. */
    private var pressed: Long? = null

    private val window = object : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
    }

    private var shownAction by mutableStateOf(ACTION)
    private var shown by mutableStateOf(true)

    /** Changes nothing the hold depends on, only makes the sheet compose again. */
    private var recompositions by mutableIntStateOf(0)
    private var confirmWith by mutableStateOf<(Confirmation) -> Unit>({ confirmed += it })

    private fun test(effects: CoroutineContext = EmptyCoroutineContext, block: DesktopComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 400, height = 700, effectContext = effects, testTimeout = 5.minutes) {
            val stamps = object : KeyStamps {
                override fun of(event: KeyEvent) = KeyStamp(stamp(mainClock.currentTime), repeat, canceled, pressed)

                override fun now() = mainClock.currentTime
            }
            setContent {
                Pock8sTheme(ThemeVariant.DARK) {
                    CompositionLocalProvider(LocalKeyStamps provides stamps, LocalWindowInfo provides window) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Text("Recomposed $recompositions times")
                            if (shown) {
                                WriteConfirmation(
                                    TARGET,
                                    "The deployment runs 2 pods instead of 4.",
                                    shownAction,
                                    Friction.ConfirmSheet(holdToConfirm = true),
                                    onConfirm = confirmWith,
                                    onCancel = {},
                                    // Room to scroll, for the finger that begins a scroll on the button.
                                    modifier = Modifier.padding(bottom = 3_000.dp),
                                )
                            }
                        }
                    }
                }
            }
            mainClock.autoAdvance = false
            block()
        }

    private fun DesktopComposeUiTest.button() = onNodeWithContentDescription(shownAction)

    private fun DesktopComposeUiTest.state(): String = button().fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    private fun assertConfirmedOnce() = assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = true)), confirmed)

    private fun assertNothingConfirmed(why: String = "") = assertEquals(emptyList(), confirmed, why)

    @Test
    fun aTapDoesNotConfirm() = test {
        button().performClick()
        mainClock.advanceTimeBy(2_000)
        assertNothingConfirmed()
    }

    @Test
    fun aHoldShorterThanASecondDoesNotConfirm() = test {
        button().performTouchInput {
            down(center)
            advanceEventTime(600)
            up()
        }
        mainClock.advanceTimeBy(2_000)
        assertNothingConfirmed()
    }

    @Test
    fun aHeldSecondConfirmsOnceAtTheRelease() = test {
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_200)
        assertNothingConfirmed("not before it is let go")
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    /** The times of the finger's own events count: let go at 0.92 s no, at 1 s yes. */
    @Test
    fun aFingerIsJudgedByTheTimesOfItsEvents() = test {
        button().performTouchInput {
            down(center)
            advanceEventTime(920)
            up()
        }
        mainClock.advanceTimeBy(2_000)
        assertNothingConfirmed("let go at 0.92 s")
        button().performTouchInput {
            down(center)
            advanceEventTime(1_000)
            up()
        }
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    /** Only the release confirms, however long ago the second was over. */
    @Test
    fun aHoldThatIsNeverLetGoDoesNotConfirm() = test {
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(30_000)
        assertNothingConfirmed()
        assertEquals("Let go to confirm", state())
    }

    /**
     * The fault seen in poctos 0.6.0: Enter let go after 0.922 s reached a busy app late, and a timer that confirmed
     * was ahead of it. When the app comes to the release does not count, only what the platform stamped.
     */
    @Test
    fun aReleaseAtNinetyTwoHundredthsOfASecondThatComesLateDoesNotConfirm() = test {
        button().requestFocus()
        stamp = { 10_000 }
        button().performKeyInput { keyDown(Key.Enter) }
        // The app is busy: the release, stamped 0.922 s after the press, is handed over 1.3 s after it.
        mainClock.advanceTimeBy(1_300)
        stamp = { 10_922 }
        button().performKeyInput { keyUp(Key.Enter) }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()

        stamp = { 20_000 }
        button().performKeyInput { keyDown(Key.Enter) }
        mainClock.advanceTimeBy(1_300)
        stamp = { 21_040 }
        button().performKeyInput { keyUp(Key.Enter) }
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    @Test
    fun aKeyIsJudgedByThePlatformsTimes() = test {
        button().requestFocus()
        fun hold(pressed: Long?, released: Long?) {
            stamp = { pressed }
            button().performKeyInput { keyDown(Key.Enter) }
            mainClock.advanceTimeBy(1_500)
            stamp = { released }
            button().performKeyInput { keyUp(Key.Enter) }
            mainClock.advanceTimeBy(500)
        }
        hold(5_000, 5_999)
        hold(5_000, 3_000)
        hold(null, 9_000)
        hold(5_000, null)
        hold(null, null)
        assertNothingConfirmed()
        hold(5_000, 6_000)
        assertConfirmedOnce()
    }

    @Test
    fun enterSpaceAndTheDpadCentreHoldAlike() {
        for (key in listOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)) {
            confirmed.clear()
            test {
                button().requestFocus()
                button().performKeyInput { keyDown(key) }
                mainClock.advanceTimeBy(500)
                button().performKeyInput { keyUp(key) }
                mainClock.advanceTimeBy(2_000)
                assertNothingConfirmed("a short $key")
                button().performKeyInput { keyDown(key) }
                mainClock.advanceTimeBy(1_200)
                button().performKeyInput { keyUp(key) }
                mainClock.advanceTimeBy(500)
                assertConfirmedOnce()
            }
        }
    }

    /** A key let go when the platform took the press away, as Android does when the window loses the focus. */
    @Test
    fun aCanceledReleaseDoesNotConfirm() = test {
        button().requestFocus()
        button().performKeyInput { keyDown(Key.Enter) }
        mainClock.advanceTimeBy(1_500)
        canceled = true
        button().performKeyInput { keyUp(Key.Enter) }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /**
     * A screen that goes away under the finger (a lock removes it, the sheet closes) ends its hold; a desktop test cannot
     * send the platform's cancel of a touch, which ends the gesture the same way, by stopping its coroutine.
     */
    @Test
    fun aButtonThatGoesAwayEndsItsHold() = test {
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_500)
        shown = false
        mainClock.advanceTimeBy(100)
        shown = true
        mainClock.advanceTimeBy(100)
        assertEquals("Hold for 1 second", state())
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /** The repeats of a key held since before the button had the focus: a press that began on another control or window. */
    @Test
    fun aRepeatBeginsNoHold() = test {
        pressed = mainClock.currentTime
        mainClock.advanceTimeBy(100)
        button().requestFocus()
        repeat = true
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
        mainClock.advanceTimeBy(1_500)
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
        repeat = false
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyUp))
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
        assertEquals("Hold for 1 second", state())
    }

    /**
     * After a touch Android may take the first key down to leave touch mode, and only the repeats come. A press that
     * began after the button and the window had the focus holds from its first repeat on, and is judged from there.
     */
    @Test
    fun theRepeatsOfAPressBegunHereHoldFromTheFirstRepeat() = test {
        button().requestFocus()
        mainClock.advanceTimeBy(100)
        fun holdByRepeats(releasedAfter: Long) {
            pressed = mainClock.currentTime
            mainClock.advanceTimeBy(500)
            repeat = true
            button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            mainClock.advanceTimeBy(releasedAfter)
            repeat = false
            button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyUp))
            mainClock.advanceTimeBy(500)
        }
        holdByRepeats(releasedAfter = 700)
        assertNothingConfirmed("a second from the press, not from the first repeat")
        holdByRepeats(releasedAfter = 1_100)
        assertConfirmedOnce()
    }

    /** The button kept its focus while another window had it: a key pressed there, then held into this window, begins nothing. */
    @Test
    fun theRepeatsOfAPressBegunInAnotherWindowBeginNoHold() = test {
        button().requestFocus()
        mainClock.advanceTimeBy(100)
        window.isWindowFocused = false
        mainClock.advanceTimeBy(100)
        pressed = mainClock.currentTime
        mainClock.advanceTimeBy(100)
        window.isWindowFocused = true
        mainClock.advanceTimeBy(100)
        repeat = true
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
        mainClock.advanceTimeBy(1_500)
        repeat = false
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyUp))
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /** A held key repeats its key down: the repeats go on with the hold that began with the first one. */
    @Test
    fun theRepeatsOfTheHeldKeyKeepItsHold() = test {
        button().requestFocus()
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
        mainClock.advanceTimeBy(500)
        repeat = true
        repeat(10) {
            button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            mainClock.advanceTimeBy(50)
        }
        mainClock.advanceTimeBy(200)
        repeat = false
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyUp))
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    /** Two short presses whose first release was lost: the second press is new and ends the hold, it is no repeat. */
    @Test
    fun aNewPressOfTheHeldKeyEndsTheHold() = test {
        button().requestFocus()
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
        mainClock.advanceTimeBy(300)
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
        mainClock.advanceTimeBy(1_200)
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyUp))
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /**
     * A key held on after something else ended its hold: its repeats must not begin a new one. The press began after
     * the focus, so the repeats would hold by themselves; the hold here already met it, and it has to start over.
     */
    @Test
    fun theRepeatsOfAKeyWhoseHoldEndedBeginNoHold() {
        val disturbances = listOf<Pair<String, DesktopComposeUiTest.() -> Unit>>(
            "another outcome on the button" to { shownAction = "Scale deployment api" },
            "a finger on the button" to { button().performTouchInput { down(center) } },
            "a second hold key" to {
                val enter = pressed
                pressed = mainClock.currentTime
                button().performKeyPress(KeyEvent(Key.Spacebar, KeyEventType.KeyDown))
                button().performKeyPress(KeyEvent(Key.Spacebar, KeyEventType.KeyUp))
                pressed = enter
            },
            "a new press of the held key" to {
                pressed = mainClock.currentTime
                button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            },
        )
        for ((case, disturb) in disturbances) {
            confirmed.clear()
            shownAction = ACTION
            repeat = false
            test {
                button().requestFocus()
                mainClock.advanceTimeBy(100)
                pressed = mainClock.currentTime
                button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
                mainClock.advanceTimeBy(800)
                disturb()
                mainClock.advanceTimeBy(50)
                repeat = true
                repeat(30) {
                    button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
                    mainClock.advanceTimeBy(50)
                }
                assertEquals("Hold for 1 second", state(), case)
                repeat = false
                button().performTouchInput { if (case == "a finger on the button") up() }
                button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyUp))
                mainClock.advanceTimeBy(500)
                assertNothingConfirmed(case)
            }
        }
    }

    @Test
    fun anotherKeyEndsTheHold() = test {
        button().requestFocus()
        button().performKeyInput { keyDown(Key.Enter) }
        mainClock.advanceTimeBy(500)
        button().performKeyInput {
            keyDown(Key.Tab)
            keyUp(Key.Tab)
        }
        mainClock.advanceTimeBy(1_000)
        button().requestFocus()
        button().performKeyInput { keyUp(Key.Enter) }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /** The key up goes where the focus is now: the hold must not wait for it, also when the focus comes back. */
    @Test
    fun aFocusThatLeftAndCameBackDoesNotConfirm() = test {
        button().requestFocus()
        button().performKeyInput { keyDown(Key.Enter) }
        mainClock.advanceTimeBy(1_500)
        onNodeWithText("Cancel").requestFocus()
        mainClock.advanceTimeBy(100)
        button().requestFocus()
        button().performKeyInput { keyUp(Key.Enter) }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /** The app went to the background, a system prompt or the lock took the window: the press is over. */
    @Test
    fun aLostWindowEndsTheHoldAlsoWhenItComesBack() = test {
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_200)
        window.isWindowFocused = false
        mainClock.advanceTimeBy(100)
        window.isWindowFocused = true
        mainClock.advanceTimeBy(100)
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed("lost and back")

        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_200)
        // Lost without a frame in between: the release asks for itself.
        window.isWindowFocused = false
        button().performTouchInput { up() }
        assertNothingConfirmed("lost at the release")
        window.isWindowFocused = true
        mainClock.advanceTimeBy(100)

        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_200)
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(100)
        assertConfirmedOnce()
    }

    /**
     * In split screen the touch that brings the focus to the window reaches it before the focus does: it holds as any
     * other. Its release still needs the focus.
     */
    @Test
    fun theTouchThatBringsTheFocusHolds() = test {
        window.isWindowFocused = false
        mainClock.advanceTimeBy(100)
        button().performTouchInput { down(center) }
        window.isWindowFocused = true
        mainClock.advanceTimeBy(1_500)
        assertEquals("Let go to confirm", state())
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    /** A touch on a window that never gets the focus: the button never says to let go, and letting go confirms nothing. */
    @Test
    fun aTouchInAWindowThatNeverGetsTheFocusDoesNotConfirm() = test {
        window.isWindowFocused = false
        mainClock.advanceTimeBy(100)
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(500)
        assertEquals("Keep holding", state())
        mainClock.advanceTimeBy(1_000)
        assertEquals("Hold for 1 second", state())
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /** A key comes only to the focused window: one that comes without the focus begins nothing. */
    @Test
    fun noKeyHoldBeginsInAWindowWithoutTheFocus() = test {
        button().requestFocus()
        window.isWindowFocused = false
        mainClock.advanceTimeBy(100)
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
        window.isWindowFocused = true
        mainClock.advanceTimeBy(1_500)
        button().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyUp))
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /** Let go over the button, but after a moment beside it, or with a second finger on it in between. */
    @Test
    fun aFingerThatLeftOrWasNotAloneDoesNotConfirm() = test {
        val between = listOf<TouchInjectionScope.() -> Unit>(
            {
                moveTo(0, Offset(center.x, -300f))
                moveTo(0, center)
            },
            {
                down(1, centerLeft + Offset(5f, 0f))
                up(1)
            },
        )
        for ((number, act) in between.withIndex()) {
            button().performTouchInput { down(0, center) }
            mainClock.advanceTimeBy(1_500)
            button().performTouchInput { act() }
            mainClock.advanceTimeBy(1_500)
            button().performTouchInput { up(0) }
            mainClock.advanceTimeBy(500)
            assertNothingConfirmed("case $number")
        }
    }

    /** The finger stays on the button all the while, and its move belongs to the scroll. */
    @Test
    fun aFingerThatScrollsDoesNotConfirm() = test {
        button().performTouchInput { down(bottomCenter - Offset(0f, 2f)) }
        mainClock.advanceTimeBy(1_500)
        button().performTouchInput { repeat(4) { moveBy(Offset(0f, -10f)) } }
        mainClock.advanceTimeBy(100)
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    @Test
    fun aKeyAndAFingerAtOnceDoNotConfirm() = test {
        button().requestFocus()
        button().performKeyInput { keyDown(Key.Enter) }
        mainClock.advanceTimeBy(1_500)
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_500)
        button().performTouchInput { up() }
        button().performKeyInput { keyUp(Key.Enter) }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    /** A mouse holds with its primary button alone. */
    @Test
    fun anotherMouseButtonDoesNotHold() = test {
        button().performMouseInput {
            moveTo(center)
            press(MouseButton.Secondary)
        }
        mainClock.advanceTimeBy(1_500)
        button().performMouseInput { release(MouseButton.Secondary) }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
        button().performMouseInput { press(MouseButton.Primary) }
        mainClock.advanceTimeBy(1_200)
        button().performMouseInput { release(MouseButton.Primary) }
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    /** The screen composes again while the finger holds: the hold goes on, and the release confirms with what is shown now. */
    @Test
    fun aRecompositionMidHoldKeepsTheHold() = test {
        val later = mutableListOf<Confirmation>()
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(400)
        recompositions++
        confirmWith = { later += it }
        mainClock.advanceTimeBy(800)
        assertEquals("Let go to confirm", state())
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed("the confirmation goes to the callback shown at the release")
        assertEquals(listOf<Confirmation>(Confirmation.Sheet(held = true)), later)
    }

    /** Another outcome on the button is another question, also when it comes back to the first before the release. */
    @Test
    fun aHoldAnswersOnlyTheQuestionItBeganWith() = test {
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_500)
        assertEquals("Let go to confirm", state())
        shownAction = "Scale deployment api"
        mainClock.advanceTimeBy(100)
        assertEquals("Hold for 1 second", state())
        shownAction = ACTION
        mainClock.advanceTimeBy(100)
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertNothingConfirmed()
    }

    @Test
    fun aScreenReadersLongPressConfirmsOnce() = test {
        button().performSemanticsAction(SemanticsActions.OnLongClick)
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    /** TalkBack's double tap and hold may come as its action and as a touch: one gesture, one confirmation. */
    @Test
    fun theLongPressOfAScreenReaderEndsTheTouchThatCameWithIt() = test {
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_500)
        button().performSemanticsAction(SemanticsActions.OnLongClick)
        mainClock.advanceTimeBy(100)
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    /** The hold is timed, not animated, so an animator duration scale cannot shorten it. */
    @Test
    fun aShortPressDoesNotConfirmWithAnimationsOff() = shortPressAt(animatorScale = 0f)

    @Test
    fun aShortPressDoesNotConfirmWithFastAnimations() = shortPressAt(animatorScale = 0.5f)

    private fun shortPressAt(animatorScale: Float) = test(scale(animatorScale)) {
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(600)
        assertEquals("Keep holding", state())
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(2_000)
        assertNothingConfirmed("a 600 ms press at animator scale $animatorScale")
    }

    @Test
    fun aHeldSecondStillConfirmsWithAnimationsOff() = test(scale(0f)) {
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(900)
        assertNothingConfirmed("not before the second is over")
        mainClock.advanceTimeBy(300)
        assertNothingConfirmed("not before it is let go")
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertConfirmedOnce()
    }

    /** Only then: at rest a live region would be read as soon as the question is there, before its title. */
    @Test
    fun theHoldIsAnnouncedWhileItRuns() = test {
        fun live() = button().fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion)
        assertEquals("Hold for 1 second", state())
        assertEquals(null, live())
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(100)
        assertEquals("Keep holding", state())
        mainClock.advanceTimeBy(1_000)
        assertEquals("Let go to confirm", state())
        assertEquals(LiveRegionMode.Polite, live())
        button().performTouchInput { up() }
        mainClock.advanceTimeBy(300)
        assertEquals("Hold for 1 second", state())
        assertEquals(null, live())
    }

    /** The button must not shrink from under the finger: every step's words have their room from the start. */
    @Test
    fun theButtonKeepsItsSizeThroughAHold() = test {
        fun bounds() = button().fetchSemanticsNode().boundsInRoot
        val idle = bounds()
        button().performTouchInput { down(center) }
        mainClock.advanceTimeBy(500)
        assertEquals(idle, bounds())
        mainClock.advanceTimeBy(1_000)
        assertEquals(idle, bounds())
        assertEquals("Let go to confirm", state())
    }

    private fun scale(factor: Float): CoroutineContext = object : MotionDurationScale {
        override val scaleFactor: Float = factor
    }

    private companion object {
        const val ACTION = "Scale deployment web"
        val TARGET = WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "shop", "Deployment", listOf("web"))
    }
}
