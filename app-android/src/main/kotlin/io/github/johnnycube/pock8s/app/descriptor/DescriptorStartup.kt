package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReloadDescriptors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Loads the app's descriptors once at start (backlog M6-2, M6-4): on [dispatcher], never on the main thread, so the first
 * screen never waits for the packs to parse. A list opened before the load ends shows the generic view and gets its
 * descriptor when the catalog arrives; nothing calls a saved sort lost before then (`DescribedList.catalogLoaded`).
 *
 * The built-in packs load first, without the database; then [reload] loads them again with the user's trusted files,
 * which wait for the database to open. Both run under [reload]'s lock, so a trust made meanwhile is never undone by the
 * packs-only load. A file not yet trusted never loads.
 */
class DescriptorStartup(
    private val reload: ReloadDescriptors,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    fun start(): Job = scope.launch(dispatcher) {
        reload.packsOnly()
        reload()
    }
}
