package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.JoinSameLogins
import kotlinx.coroutines.flow.first

/**
 * What runs after every unlock: once the database is open, clusters whose logins have the same settings are joined on one
 * ([JoinSameLogins]), and the vault loses the credentials that an import cut off by the end of the process left without a
 * cluster (`ClusterStore.removeLeftBehind`).
 *
 * It does not open the database: `DatabaseGate` does that after every unlock, and a second try here would count twice
 * towards the failures in a row that offer Reset local data. The app lock starts this before the gate is composed, so it
 * waits for the state that follows the one it found; an open database is that at once. A lock cancels the wait.
 *
 * Not when the database did not open: the sweep would see no clusters. And not in a process that moved a database aside for
 * a lost key, nor while that loss is not told to the user: every entry of the vault would look left behind, and the
 * credentials would go in the same moment as the list (gap item 3b). Once the user has been told, the first sweep in a later
 * process removes them.
 *
 * One for the app, so the graph test can tell that the lock runs this one.
 */
@Inject
@SingleIn(AppScope::class)
class SweepAfterUnlock(
    private val database: LocalDatabase,
    private val store: ClusterStore,
    private val joinSameLogins: JoinSameLogins,
) {
    suspend operator fun invoke() {
        val before = database.state.value
        val settled = if (before == DatabaseState.Open) {
            before
        } else {
            database.state.first { it != before && (it == DatabaseState.Open || it is DatabaseState.Failed) }
        }
        if (settled != DatabaseState.Open) return
        if (database.replacedInThisProcess || database.listLost.value) return
        // First, so the logins it leaves without a cluster go in the same sweep.
        joinSameLogins()
        store.removeLeftBehind()
    }

    /** Whether it sweeps through [store]; for the app's graph test. */
    fun sweepsThrough(store: ClusterStore): Boolean = this.store === store
}
