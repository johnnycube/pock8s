package io.github.johnnycube.pock8s.app.database

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.testing.FakeLocalDatabase
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseFailure
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseScreenState
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseTags
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** Gap item 3d: a database that does not open after the unlock gets a screen with a way on, not a crash. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class DatabaseGateTest {
    init {
        // The app hides other apps' overlays over every activity of its process, this test's too.
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createComposeRule()

    private val database = FakeLocalDatabase()
    private var resets = 0
    private val reset = LocalDataReset(
        reset = {
            resets++
            database.moveAside()
            Outcome.Success(Unit)
        },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    private fun gate() = compose.setContent {
        Pock8sTheme(ThemeVariant.DARK) {
            DatabaseGate(database, reset) { BasicText("shell", Modifier.testTag(SHELL)) }
        }
    }

    @Test
    fun `an open database shows the shell at once`() {
        gate()
        compose.onNodeWithTag(SHELL).assertExists()
        compose.onNodeWithTag(DatabaseTags.SCREEN).assertDoesNotExist()
    }

    @Test
    fun `a corrupt database shows the screen, not the shell, and Try again opens it once it reads`() {
        database.opens += true
        gate()
        compose.onNodeWithTag(DatabaseTags.SCREEN).assertExists()
        compose.onNodeWithTag(SHELL).assertDoesNotExist()
        compose.onNodeWithTag(DatabaseTags.RESET).assertExists()

        compose.onNodeWithTag(DatabaseTags.TRY_AGAIN).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SHELL).assertExists()
    }

    @Test
    fun `Reset local data asks first, Keep does nothing, and the confirmation resets and opens an empty one`() {
        database.opens += true
        gate()
        compose.onNodeWithTag(DatabaseTags.RESET).performClick()
        compose.onNodeWithTag(DatabaseTags.KEEP).performClick()
        compose.waitForIdle()
        assertEquals(0, resets)
        compose.onNodeWithTag(DatabaseTags.CONFIRM_RESET).assertDoesNotExist()

        compose.onNodeWithTag(DatabaseTags.RESET).performClick()
        compose.onNodeWithTag(DatabaseTags.CONFIRM_RESET).performClick()
        compose.waitForIdle()
        assertEquals(1, resets)
        assertEquals(1, database.movedAside)
        // The gate opens what the reset left.
        compose.onNodeWithTag(SHELL).assertExists()
    }

    @Test
    fun `a failure that may pass offers no reset at first`() {
        database.opens += false
        gate()
        compose.onNodeWithTag(DatabaseTags.TRY_AGAIN).assertExists()
        compose.onNodeWithTag(DatabaseTags.RESET).assertDoesNotExist()
    }

    @Test
    fun `a lost list is told before the shell until Continue`() {
        val lost = FakeLocalDatabase(lost = true)
        compose.setContent {
            Pock8sTheme(ThemeVariant.DARK) { DatabaseGate(lost, reset) { BasicText("shell", Modifier.testTag(SHELL)) } }
        }
        compose.onNodeWithTag(SHELL).assertDoesNotExist()
        compose.onNodeWithTag(DatabaseTags.CONTINUE).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SHELL).assertExists()
    }

    @Test
    fun `the screen keeps the last failure while a try runs and names an incomplete reset`() {
        val lasting = DatabaseState.Failed(mayPass = false)
        assertEquals(
            DatabaseScreenState(failure = DatabaseFailure.LASTING, trying = true),
            databaseScreenState(DatabaseState.Opening, lasting, LocalDataReset.State.IDLE, asking = true, listLost = false),
        )
        assertEquals(
            DatabaseScreenState(failure = DatabaseFailure.RESET_INCOMPLETE, asking = true),
            databaseScreenState(lasting, lasting, LocalDataReset.State.INCOMPLETE, asking = true, listLost = false),
        )
        assertEquals(
            DatabaseScreenState(failure = DatabaseFailure.PASSING_AGAIN),
            databaseScreenState(DatabaseState.Failed(mayPass = true, inARow = 3), null, LocalDataReset.State.IDLE, false, false),
        )
        assertEquals(DatabaseScreenState(), databaseScreenState(DatabaseState.Opening, null, LocalDataReset.State.IDLE, true, false))
    }

    @Test
    fun `a reset that fails is told`() {
        val failing =
            LocalDataReset({ Outcome.Failure(KubeFailure.ResetIncomplete) }, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
        failing.start()
        assertEquals(LocalDataReset.State.INCOMPLETE, failing.state.value)
        failing.forget()
        assertEquals(LocalDataReset.State.IDLE, failing.state.value)
    }

    private companion object {
        const val SHELL = "shell"
    }
}
