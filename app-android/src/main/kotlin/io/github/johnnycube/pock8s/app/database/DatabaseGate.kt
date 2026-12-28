package io.github.johnnycube.pock8s.app.database

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseFailure
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseIntent
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseScreen
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseScreenState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Opens [database] after the unlock and shows [content] only once that worked and the user's descriptors in it are
 * loaded: [descriptorsLoadedFor] is the opening they were read from (`DescriptorStartup.loadedFor`). The shell and
 * every screen behind it read the database; a failure to open it gets this screen instead of a crash in one of them, and
 * the same crash after every unlock. It is composed anew with every unlock (`LockGate` drops it while locked), so each
 * unlock after a failure tries again by itself, once: the sweep after the unlock (`SweepAfterUnlock`) waits for this open
 * and makes no try of its own. Once open, the database stays open until the process ends, and later unlocks find
 * [content] at once.
 *
 * A list lost with its key is told here once, before the shell, until the user taps Continue; a later process tells it again
 * until then.
 */
@Composable
fun DatabaseGate(
    database: LocalDatabase,
    reset: LocalDataReset,
    descriptorsLoadedFor: StateFlow<Int>,
    content: @Composable () -> Unit,
) {
    val state by database.state.collectAsStateWithLifecycle()
    val listLost by database.listLost.collectAsStateWithLifecycle()
    val ready by remember(database, descriptorsLoadedFor) { shellReady(database, descriptorsLoadedFor) }
        .collectAsStateWithLifecycle(initialValue = isShellReady(database, descriptorsLoadedFor))
    LaunchedEffect(database) {
        database.open()
        // A reset moves the database aside after its vault part has locked the app; an unlock in between opened the old one.
        database.state.collect { if (it == DatabaseState.Closed) database.open() }
    }
    if (ready) {
        content()
        return
    }
    val scope = rememberCoroutineScope()
    val resetState by reset.state.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf(false) }
    // What failed stays on the screen while the next try runs.
    var lastFailure by remember { mutableStateOf<DatabaseState.Failed?>(null) }
    LaunchedEffect(state) { (state as? DatabaseState.Failed)?.let { lastFailure = it } }
    val screen = databaseScreenState(state, lastFailure, resetState, asking, listLost)
    BackHandler(enabled = screen.asking) { asking = false }
    DatabaseScreen(
        screen,
        onIntent = { intent ->
            when (intent) {
                DatabaseIntent.TryAgain -> {
                    reset.forget()
                    scope.launch { database.open() }
                }
                DatabaseIntent.AskReset -> asking = true
                DatabaseIntent.KeepData -> asking = false
                DatabaseIntent.ConfirmReset -> {
                    asking = false
                    reset.start()
                }
                DatabaseIntent.Continue -> scope.launch { database.acknowledgeLoss() }
            }
        },
    )
}

/**
 * Whether the shell may be composed, as one value: collected each on its own, the open state can reach a frame before the
 * opening and the lost list that belong to it.
 */
private fun shellReady(database: LocalDatabase, descriptorsLoadedFor: StateFlow<Int>): Flow<Boolean> =
    combine(database.state, database.openings, database.listLost, descriptorsLoadedFor) { _, _, _, _ ->
        isShellReady(database, descriptorsLoadedFor)
    }

/** Reads the state first: [LocalDatabase] sets the others before it says open, so they are of that opening or a later one. */
private fun isShellReady(database: LocalDatabase, descriptorsLoadedFor: StateFlow<Int>): Boolean =
    database.state.value == DatabaseState.Open &&
        !database.listLost.value &&
        descriptorsLoadedFor.value == database.openings.value

/** What the database screen shows. [lastFailure] is the failure of the last try, kept while the next one runs. */
internal fun databaseScreenState(
    state: DatabaseState,
    lastFailure: DatabaseState.Failed?,
    reset: LocalDataReset.State,
    asking: Boolean,
    listLost: Boolean,
): DatabaseScreenState {
    val failed = state as? DatabaseState.Failed ?: lastFailure.takeIf { state != DatabaseState.Open }
    val failure = when {
        // Before an unfinished reset: another one would not help here either.
        failed?.softwareKeys == true -> DatabaseFailure.SOFTWARE_KEYS
        reset == LocalDataReset.State.INCOMPLETE -> DatabaseFailure.RESET_INCOMPLETE
        else -> failed?.let(DatabaseFailure::of)
    }
    val trying = failure != null && (state !is DatabaseState.Failed || reset == LocalDataReset.State.RUNNING)
    return DatabaseScreenState(
        failure = failure,
        trying = trying,
        asking = asking && failure?.offersReset == true && !trying,
        listLost = listLost,
    )
}
