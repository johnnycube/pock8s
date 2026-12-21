package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Loads the app's descriptors once at start (backlog M6-2): on [dispatcher], never on the main thread, so the first screen
 * never waits for the packs to parse. A list opened before the load ends shows the generic view and gets its descriptor
 * when the catalog arrives; nothing calls a saved sort lost before then (`DescribedList.catalogLoaded`).
 *
 * The user's own descriptors are stored from step A7 on; until then only the built-in packs load.
 */
class DescriptorStartup(
    private val load: LoadDescriptors,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    fun start(): Job = scope.launch(dispatcher) { load() }
}
