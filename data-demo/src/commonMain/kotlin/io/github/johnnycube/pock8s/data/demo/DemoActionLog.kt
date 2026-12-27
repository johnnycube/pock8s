package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.port.ActionLogStore

/**
 * The action log of the app, [real], without the demo cluster: what is done there changes nothing outside the app's memory, and its
 * rows would push out those of real clusters, since the log keeps only its newest. The row's cluster id decides, never a name.
 * Only [append] writes a row today; a second writing method of the store would have to leave the demo out here as well.
 */
class DemoActionLog(private val real: ActionLogStore) : ActionLogStore by real {
    override suspend fun append(entry: ActionLogEntry) {
        if (!entry.cluster.isDemo) real.append(entry)
    }
}
