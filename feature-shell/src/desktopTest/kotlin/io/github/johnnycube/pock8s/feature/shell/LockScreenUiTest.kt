package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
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
     * Unlock stays first after every failure, so a Keystore that did not answer once costs no credentials (gap item 3a).
     * Reset vault comes below it for each failure that may never pass, a damaged vault included (3c). It deletes what may
     * still be intact, so a tap does not reset: only a hold, or a screen reader's long press, does (review V1).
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

    /** What anyone holding the phone can bring about (wrong fingers, a prompt left alone) never offers the reset (review V1). */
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

    /** A reset that did not finish says so in its own words, not as an unlock that failed (review V2). */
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
}
