package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseFailure
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseIntent
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseScreen
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseScreenState
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseTags
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.assertOnlyTheSheetIsInReach
import kotlin.test.Test
import kotlin.test.assertEquals

/** The database screen: its goldens and its buttons. */
@OptIn(ExperimentalTestApi::class)
class DatabaseScreenTest {
    private val sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)

    private fun capture(name: String, state: DatabaseScreenState) {
        ScreenshotMatrix.capture("database-$name", sizes = sizes) { DatabaseScreen(state, onIntent = {}) }
        ScreenshotMatrix.captureLargeFont("database-$name", height = 1100) { DatabaseScreen(state, onIntent = {}) }
    }

    @Test fun `a failure that may pass`() = capture("passing", DatabaseScreenState(failure = DatabaseFailure.PASSING))

    @Test fun `a key the Keystore does not give`() =
        capture("keystore", DatabaseScreenState(failure = DatabaseFailure.KEYSTORE_SILENT))

    @Test fun `a key the Keystore still does not give`() =
        capture("keystore-again", DatabaseScreenState(failure = DatabaseFailure.KEYSTORE_STILL_SILENT))

    @Test fun `a device with software keys only`() =
        capture("software-keys", DatabaseScreenState(failure = DatabaseFailure.SOFTWARE_KEYS))

    /** The text of a lost list sends the user to the home screen, which never comes here; the note of it stays. */
    @Test
    fun `software keys offer nothing, not even by a question that was open`() {
        val failed = DatabaseState.Failed(mayPass = false, inARow = 9, softwareKeys = true)
        assertEquals(DatabaseFailure.SOFTWARE_KEYS, DatabaseFailure.of(failed))
        for (lost in listOf(false, true)) {
            val state = DatabaseScreenState(failure = DatabaseFailure.of(failed), asking = true, listLost = lost)
            ScreenshotMatrix.render(
                ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
                content = { DatabaseScreen(state, onIntent = {}) },
            ) {
                onNodeWithText("pock8s cannot run on this device").assertExists()
                onNodeWithText(LockScreenUiTest.SOFTWARE_KEYS).assertExists()
                onAllNodesWithText("Nothing was deleted.").assertCountEquals(if (lost) 0 else 1)
                onNodeWithText("home screen", substring = true).assertDoesNotExist()
                onNode(hasClickAction()).assertDoesNotExist()
            }
        }
    }

    /** The reset waits for three tries and a lock of the phone. */
    @Test
    fun `a withheld key is told apart, and its reset waits for a lock of the phone`() {
        fun of(inARow: Int, locked: Boolean) =
            DatabaseFailure.of(DatabaseState.Failed(mayPass = true, inARow = inARow, keystore = true, acrossDeviceLock = locked))
        assertEquals(DatabaseFailure.KEYSTORE_SILENT, of(1, locked = true))
        assertEquals(DatabaseFailure.KEYSTORE_SILENT, of(9, locked = false))
        assertEquals(DatabaseFailure.KEYSTORE_STILL_SILENT, of(3, locked = true))
        assertEquals(DatabaseFailure.PASSING_AGAIN, DatabaseFailure.of(DatabaseState.Failed(mayPass = true, inARow = 3)))
    }

    @Test fun `a lasting failure`() = capture("lasting", DatabaseScreenState(failure = DatabaseFailure.LASTING))

    @Test fun `the question before the reset`() = capture(
        "reset-question",
        DatabaseScreenState(failure = DatabaseFailure.LASTING, asking = true),
    )

    @Test fun `a lost list`() = capture("list-lost", DatabaseScreenState(listLost = true))

    @Test
    fun `Try again comes first, the reset only after its question`() {
        val intents = mutableListOf<DatabaseIntent>()
        ScreenshotMatrix.render(
            ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
            content = { DatabaseScreen(DatabaseScreenState(failure = DatabaseFailure.LASTING), onIntent = { intents += it }) },
        ) {
            onNodeWithTag(DatabaseTags.TRY_AGAIN).performClick()
            onNodeWithTag(DatabaseTags.RESET).performClick()
            onNodeWithTag(DatabaseTags.CONFIRM_RESET).assertDoesNotExist()
        }
        assertEquals(listOf(DatabaseIntent.TryAgain, DatabaseIntent.AskReset), intents)
    }

    @Test
    fun `the question confirms or keeps`() {
        val intents = mutableListOf<DatabaseIntent>()
        ScreenshotMatrix.render(
            ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
            content = {
                DatabaseScreen(DatabaseScreenState(failure = DatabaseFailure.LASTING, asking = true), onIntent = { intents += it })
            },
        ) {
            onNodeWithTag(DatabaseTags.KEEP).performClick()
            onNodeWithTag(DatabaseTags.CONFIRM_RESET).performClick()
        }
        assertEquals(listOf(DatabaseIntent.KeepData, DatabaseIntent.ConfirmReset), intents)
    }

    @Test
    fun `no reset for a failure that may pass, and none while a try runs`() {
        ScreenshotMatrix.render(
            ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
            content = { DatabaseScreen(DatabaseScreenState(failure = DatabaseFailure.PASSING, asking = true), onIntent = {}) },
        ) {
            onNodeWithTag(DatabaseTags.RESET).assertDoesNotExist()
            onNodeWithTag(DatabaseTags.CONFIRM_RESET).assertDoesNotExist()
        }
        ScreenshotMatrix.render(
            ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
            content = {
                DatabaseScreen(DatabaseScreenState(failure = DatabaseFailure.LASTING, trying = true, asking = true), onIntent = {})
            },
        ) {
            onNodeWithTag(DatabaseTags.CONFIRM_RESET).assertDoesNotExist()
        }
    }

    /** This screen comes before the shell, and closes itself off. */
    @Test
    fun `the question closes off the screen behind it and has one title`() = ScreenshotMatrix.render(
        ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
        content = { DatabaseScreen(DatabaseScreenState(failure = DatabaseFailure.LASTING, asking = true), onIntent = {}) },
    ) {
        assertOnlyTheSheetIsInReach()
        onAllNodes(isHeading()).assertCountEquals(1)
    }

    @Test
    fun `after a try that failed Try again has the keyboard's focus again`() {
        var state by mutableStateOf(DatabaseScreenState(failure = DatabaseFailure.PASSING))
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = { DatabaseScreen(state, {}) }) {
            onRoot().performKeyInput { pressKey(Key.Tab) }
            onNodeWithTag(DatabaseTags.TRY_AGAIN).assertIsFocused()
            state = state.copy(trying = true)
            waitForIdle()
            state = state.copy(trying = false)
            waitForIdle()
            onNodeWithTag(DatabaseTags.TRY_AGAIN).assertIsFocused()
        }
    }
}
