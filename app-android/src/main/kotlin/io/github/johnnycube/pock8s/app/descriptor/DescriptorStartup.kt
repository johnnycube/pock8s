package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReloadDescriptors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * Loads the app's descriptors from the start of the process on (backlog M6-2, M6-4): on [dispatcher], never on the main
 * thread.
 *
 * The built-in packs load first, without the database. The user's trusted files follow once [database] is open, and again
 * after every later open, as after a reset. This never opens it: that is `DatabaseGate`'s, after the unlock, where a failure
 * has a screen (review finding H1). All loads run under [reload]'s lock, so a trust made meanwhile is never undone by the
 * packs-only load. A file not yet trusted never loads.
 *
 * `DatabaseGate` holds the shell until [loadedFor] is the database's last opening. Until then the catalog has the packs
 * alone, or after a reset the old database's files, and a screen would offer the actions of a pack the user replaced and
 * call a sort by their column lost.
 */
class DescriptorStartup(
    private val reload: ReloadDescriptors,
    private val database: LocalDatabase,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val loaded = MutableStateFlow(0)

    /** The opening ([LocalDatabase.openings]) whose files the last load read, or tried to read; 0 before the first. */
    val loadedFor: StateFlow<Int> = loaded.asStateFlow()

    /** The job follows the database for as long as [scope] lives. */
    fun start(): Job = scope.launch(dispatcher) {
        reload.packsOnly()
        // The openings, not the state: an open that comes while a load runs is a new number and brings one more load, where
        // the state would be the same again.
        database.openings.filter { it > 0 }.collect { opening ->
            reload()
            loaded.value = opening
        }
    }
}
