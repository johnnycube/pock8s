package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The local database without a file. [opens] answers each [open] in turn and then opens; a `false` is a failure that may
 * pass, a `true` one that lasts. [steps] records what happened, for tests of the order.
 */
class FakeLocalDatabase(
    var replaced: Boolean = false,
    lost: Boolean = false,
    private val steps: MutableList<String> = mutableListOf(),
) : LocalDatabase {
    val opens: ArrayDeque<Boolean> = ArrayDeque()
    var failingMoveAside: Boolean = false
    var openCount: Int = 0
        private set
    var movedAside: Int = 0
        private set

    private val mutableState = MutableStateFlow<DatabaseState>(DatabaseState.Closed)
    private val mutableOpenings = MutableStateFlow(0)
    private val mutableListLost = MutableStateFlow(lost)
    override val state: StateFlow<DatabaseState> = mutableState.asStateFlow()
    override val openings: StateFlow<Int> = mutableOpenings.asStateFlow()
    override val listLost: StateFlow<Boolean> = mutableListLost.asStateFlow()
    override val replacedInThisProcess: Boolean get() = replaced

    var deviceLocks: Int = 0
        private set

    override fun deviceLocked() {
        deviceLocks++
    }

    override suspend fun open() {
        if (mutableState.value == DatabaseState.Open) return
        openCount++
        val previous = mutableState.value as? DatabaseState.Failed
        mutableState.value = when (val lasting = opens.removeFirstOrNull()) {
            null -> DatabaseState.Open.also { mutableOpenings.value++ }
            else -> DatabaseState.Failed(mayPass = !lasting, inARow = (previous?.inARow ?: 0) + 1)
        }
        steps += "open"
    }

    override suspend fun acknowledgeLoss() {
        mutableListLost.value = false
    }

    override suspend fun moveAside() {
        if (failingMoveAside) throw IllegalStateException("the file stays")
        movedAside++
        mutableState.value = DatabaseState.Closed
        mutableListLost.value = false
        steps += "move aside"
    }
}
