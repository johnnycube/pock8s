package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import kotlinx.coroutines.flow.Flow

/**
 * The action log of the app, [real], without the demo cluster: what is done there changes nothing outside the app's memory, and its
 * rows would push out those of real clusters, since the log keeps only its newest. The row's cluster id decides, never a name.
 *
 * Every method of the store is written out, so a new one is a decision here: one that writes has to leave the demo out as well.
 */
class DemoActionLog(private val real: ActionLogStore) : ActionLogStore {
    override suspend fun append(entry: ActionLogEntry) {
        if (!entry.cluster.isDemo) real.append(entry)
    }

    override suspend fun all(): List<ActionLogEntry> = real.all()

    override fun observeCount(): Flow<Long> = real.observeCount()
}
