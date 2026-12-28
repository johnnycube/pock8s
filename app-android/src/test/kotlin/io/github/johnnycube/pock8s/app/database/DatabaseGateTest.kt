package io.github.johnnycube.pock8s.app.database

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import io.github.johnnycube.pock8s.domain.testing.FakeLocalDatabase
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseFailure
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseScreenState
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseTags
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A database that does not open after the unlock gets a screen with a way on, not a crash. */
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

    /** The descriptors of every opening load at once, but where a test says otherwise. */
    private var loadedFor: StateFlow<Int> = database.openings
    private val reset = LocalDataReset(
        reset = {
            resets++
            database.moveAside()
            Outcome.Success(Unit)
        },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    private fun gate(database: LocalDatabase = this.database) = compose.setContent {
        Pock8sTheme(ThemeVariant.DARK) {
            DatabaseGate(database, reset, loadedFor) { BasicText("shell", Modifier.testTag(SHELL)) }
        }
    }

    @Test
    fun `an open database shows the shell at once`() {
        gate()
        compose.onNodeWithTag(SHELL).assertExists()
        compose.onNodeWithTag(DatabaseTags.SCREEN).assertDoesNotExist()
    }

    /** Before the user's files are read, the catalog offers the actions of a pack they replaced. */
    @Test
    fun `the shell waits until the user's descriptors of this opening are loaded, after a reset too`() {
        val loaded = MutableStateFlow(0)
        loadedFor = loaded
        gate()
        assertEquals(DatabaseState.Open, database.state.value)
        compose.onNodeWithTag(SHELL).assertDoesNotExist()
        compose.onNodeWithTag(DatabaseTags.RESET).assertDoesNotExist()

        loaded.value = 1
        compose.waitForIdle()
        compose.onNodeWithTag(SHELL).assertExists()

        runBlocking { database.moveAside() }
        compose.waitForIdle()
        assertEquals(DatabaseState.Open, database.state.value, "the gate opened the new one")
        compose.onNodeWithTag(SHELL).assertDoesNotExist()
        loaded.value = 2
        compose.waitForIdle()
        compose.onNodeWithTag(SHELL).assertExists()
    }

    /**
     * Each flow resumes its own collector on the main thread, so a frame can see the open state and still the opening
     * before it, which equals the one last loaded.
     */
    @Test
    fun `no shell while the gate has the open state but not yet its opening, after a reset too`() {
        val loaded = MutableStateFlow(0)
        val lateOpenings = LateFlow(database.openings)
        val mayOpen = MutableStateFlow(true)
        loadedFor = loaded
        gate(object : LocalDatabase by database {
            override val openings: StateFlow<Int> = lateOpenings

            override suspend fun open() {
                mayOpen.first { it }
                database.open()
            }
        })
        compose.waitForIdle()
        assertEquals(DatabaseState.Open, database.state.value)
        compose.onNodeWithTag(SHELL).assertDoesNotExist()

        lateOpenings.delivered.value = 1
        loaded.value = 1
        compose.waitForIdle()
        compose.onNodeWithTag(SHELL).assertExists()

        mayOpen.value = false
        runBlocking { database.moveAside() }
        compose.waitForIdle()
        compose.onNodeWithTag(SHELL).assertDoesNotExist()
        mayOpen.value = true
        compose.waitForIdle()
        assertEquals(DatabaseState.Open, database.state.value, "the gate opened the new one")
        compose.onNodeWithTag(SHELL).assertDoesNotExist()
        loaded.value = 2
        compose.waitForIdle()
        compose.onNodeWithTag(SHELL).assertExists()
    }

    @Test
    fun `no shell while the gate has the open state but not yet the lost list`() {
        val lost = MutableStateFlow(false)
        val lateLost = LateFlow(lost)
        gate(object : LocalDatabase by database {
            override val listLost: StateFlow<Boolean> = lateLost

            override suspend fun open() {
                lost.value = true
                database.open()
            }
        })
        compose.waitForIdle()
        assertEquals(DatabaseState.Open, database.state.value)
        compose.onNodeWithTag(SHELL).assertDoesNotExist()

        lateLost.delivered.value = true
        compose.waitForIdle()
        compose.onNodeWithTag(DatabaseTags.CONTINUE).assertExists()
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

    /** The one failure that nothing on the phone can change: no try, no reset, and nothing goes. */
    @Test
    fun `software keys only are told without a button, and nothing is reset or moved`() {
        database.softwareKeys = true
        gate()
        compose.onNodeWithText("pock8s cannot run on this device").assertExists()
        compose.onNodeWithText("Nothing was deleted.").assertExists()
        compose.onNode(hasClickAction()).assertDoesNotExist()
        compose.onNodeWithTag(SHELL).assertDoesNotExist()
        assertEquals(1, database.openCount)
        assertEquals(0, resets)
        assertEquals(0, database.movedAside)
    }

    @Test
    fun `software keys come before an unfinished reset and close the question`() {
        val failed = DatabaseState.Failed(mayPass = false, inARow = 9, softwareKeys = true)
        LocalDataReset.State.entries.forEach { reset ->
            val shown = databaseScreenState(failed, failed, reset, asking = true, listLost = false)
            assertEquals(DatabaseFailure.SOFTWARE_KEYS, shown.failure, "$reset")
            assertFalse(shown.asking, "$reset")
        }
    }

    @Test
    fun `a lost list is told before the shell until Continue`() {
        val lost = FakeLocalDatabase(lost = true)
        compose.setContent {
            Pock8sTheme(ThemeVariant.DARK) { DatabaseGate(lost, reset, lost.openings) { BasicText("shell", Modifier.testTag(SHELL)) } }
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

    /** Has the [value] of [source] at once, but its collectors get only what the test has [delivered]. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class LateFlow<T>(source: StateFlow<T>) : StateFlow<T> by source {
        val delivered = MutableStateFlow(source.value)

        override suspend fun collect(collector: FlowCollector<T>): Nothing = delivered.collect(collector)
    }

    private companion object {
        const val SHELL = "shell"
    }
}
