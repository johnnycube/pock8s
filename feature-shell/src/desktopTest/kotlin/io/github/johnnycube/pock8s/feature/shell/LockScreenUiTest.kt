package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseFailure
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseScreen
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseScreenState
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockIntent
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreen
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreenState
import io.github.johnnycube.pock8s.feature.shell.lock.LockTags
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The lock screen offers the next step that can work: unlock, and after a failure that may never pass, reset the vault too. */
class LockScreenUiTest {
    private val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)

    @Test
    fun `unlock sends one intent and is disabled while the prompt is up`() {
        val intents = mutableListOf<LockIntent>()
        ScreenshotMatrix.render(compact, content = { LockScreen(LockScreenState(), intents::add) }) {
            onNodeWithTag(LockTags.UNLOCK).performClick()
            onNodeWithTag(LockTags.RESET_VAULT).assertDoesNotExist()
        }
        assertEquals(listOf<LockIntent>(LockIntent.Unlock), intents)
        ScreenshotMatrix.render(compact, content = { LockScreen(LockScreenState(unlocking = true), intents::add) }) {
            onNodeWithTag(LockTags.UNLOCK).assertIsNotEnabled()
        }
    }

    /**
     * Unlock stays first after every failure, so a Keystore that did not answer once costs no credentials. Reset vault
     * comes below it for each failure that may never pass, a damaged vault included. It deletes what may still be
     * intact, so a tap does not reset: only a hold, or a screen reader's long press, does.
     */
    @Test
    fun `after a failure unlock stays first and the reset below it is held, not tapped`() {
        val offering = listOf(
            LockFailure.FILE_STILL_UNAVAILABLE,
            LockFailure.KEY_INVALIDATED,
            LockFailure.DAMAGED,
            LockFailure.RESET_INCOMPLETE,
            LockFailure.FAILED,
        )
        offering.forEach { failure ->
            val intents = mutableListOf<LockIntent>()
            ScreenshotMatrix.render(compact, content = { LockScreen(LockScreenState(failure = failure), intents::add) }) {
                onNodeWithTag(LockTags.UNLOCK).performClick()
                onNodeWithTag(LockTags.RESET_VAULT).performClick()
                mainClock.advanceTimeBy(2_000)
                assertEquals(listOf<LockIntent>(LockIntent.Unlock), intents, "$failure: a tap resets nothing")
                onNodeWithTag(LockTags.RESET_VAULT).performSemanticsAction(SemanticsActions.OnLongClick)
                val unlock = onNodeWithTag(LockTags.UNLOCK).getBoundsInRoot()
                val reset = onNodeWithTag(LockTags.RESET_VAULT).getBoundsInRoot()
                assertTrue(reset.top >= unlock.bottom, "$failure: reset below unlock")
            }
            assertEquals(listOf(LockIntent.Unlock, LockIntent.ResetVault), intents, "$failure")
        }
        ScreenshotMatrix.render(compact, content = { LockScreen(LockScreenState(unlocking = true, failure = LockFailure.DAMAGED), {}) }) {
            onNodeWithTag(LockTags.RESET_VAULT).assertDoesNotExist()
        }
    }

    /** What anyone holding the phone can bring about (wrong fingers, a prompt left alone) never offers the reset. */
    @Test
    fun `a cancel, a lockout, a closed prompt, no screen lock and a file that gave no answer offer no reset`() {
        listOf(
            LockFailure.CANCELLED,
            LockFailure.TOO_MANY_TRIES,
            LockFailure.PROMPT_CLOSED,
            LockFailure.NO_SCREEN_LOCK,
            LockFailure.FILE_UNAVAILABLE,
        ).forEach { failure ->
            ScreenshotMatrix.render(compact, content = { LockScreen(LockScreenState(failure = failure), {}) }) {
                onNodeWithTag(LockTags.UNLOCK).assertExists()
                onNodeWithTag(LockTags.RESET_VAULT).assertDoesNotExist()
            }
        }
    }

    /** No try and no reset gives the device secure hardware: the reason alone, and nothing to press or to hope for. */
    @Test
    fun `a device with software keys is told so and offered nothing`() {
        val state = LockScreenState(failure = LockFailure.SOFTWARE_KEYS, obscured = true)
        for ((width, height, scale) in listOf(Triple(400, 860, 1f), Triple(320, 640, 2f), Triple(780, 360, 2f))) {
            ScreenshotMatrix.renderWindow(width, height, fontScale = scale, content = { LockScreen(state, {}) }) {
                onNodeWithText(SOFTWARE_KEYS).assertExists()
                onNodeWithText("pock8s cannot run on this device").assertExists()
                onNodeWithText("lock", substring = true).assertDoesNotExist()
                onNode(hasClickAction()).assertDoesNotExist()
                onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).assertDoesNotExist()
            }
        }
    }

    /** Held sideways with large text the reason is longer than the window, and there is no button whose focus would scroll to it. */
    @Test
    fun `a keyboard reads the reason on the lock screen to its end`() =
        assertAKeyboardReadsTheReason(SOFTWARE_KEYS) { LockScreen(LockScreenState(failure = LockFailure.SOFTWARE_KEYS), {}) }

    @Test
    fun `a keyboard reads the reason on the database's screen to its end`() =
        assertAKeyboardReadsTheReason("Nothing was deleted.") {
            DatabaseScreen(DatabaseScreenState(failure = DatabaseFailure.SOFTWARE_KEYS), {})
        }

    private fun assertAKeyboardReadsTheReason(last: String, screen: @Composable () -> Unit) =
        ScreenshotMatrix.renderWindow(780, 360, fontScale = 2f, content = screen) {
            fun end() = onNodeWithText(last).fetchSemanticsNode().run { positionInRoot.y + size.height }
            assertTrue(end() > 360, "cut at first")
            onRoot().performKeyInput { pressKey(Key.Tab) }
            repeat(4) { onRoot().performKeyInput { pressKey(Key.PageDown) } }
            waitForIdle()
            assertTrue(end() <= 360 - 16, "${end()}")
        }

    /** A reset that did not finish says so in its own words, not as an unlock that failed. */
    @Test
    fun `each failure says its own words`() {
        mapOf(
            LockFailure.RESET_INCOMPLETE to "The reset did not finish",
            LockFailure.TOO_MANY_TRIES to "Too many tries",
            LockFailure.PROMPT_CLOSED to "Android closed its prompt",
            LockFailure.NO_SCREEN_LOCK to "needs a screen lock",
            LockFailure.FILE_STILL_UNAVAILABLE to "still cannot read its vault file",
        ).forEach { (failure, words) ->
            ScreenshotMatrix.render(compact, content = { LockScreen(LockScreenState(failure = failure), {}) }) {
                onNodeWithText(words, substring = true).assertExists()
            }
        }
    }

    /** Unlock is off while the prompt is up: a prompt that failed gives the focus back, so Enter tries again. */
    @Test
    fun `after a failed prompt unlock has the keyboard's focus again`() {
        var state by mutableStateOf(LockScreenState())
        ScreenshotMatrix.render(compact, content = { LockScreen(state, {}) }) {
            onRoot().performKeyInput { pressKey(Key.Tab) }
            onNodeWithTag(LockTags.UNLOCK).assertIsFocused()
            state = LockScreenState(unlocking = true)
            waitForIdle()
            state = LockScreenState(failure = LockFailure.CANCELLED)
            waitForIdle()
            onNodeWithTag(LockTags.UNLOCK).assertIsFocused()
        }
    }

    internal companion object {
        const val SOFTWARE_KEYS =
            "This device keeps keys in software, not in secure hardware, which is typical for emulators. " +
                "pock8s needs secure hardware to protect your credentials, so it cannot run here."
    }
}
