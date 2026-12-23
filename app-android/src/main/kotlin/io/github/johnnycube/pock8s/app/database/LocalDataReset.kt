package io.github.johnnycube.pock8s.app.database

import io.github.johnnycube.pock8s.domain.model.Outcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Runs Reset local data (`ResetLocalData`) in [scope], the app's, not in the database screen's composition: the vault's
 * reset locks the app, which takes the screen away at once, and a rotation must not cut it off either. One at a time.
 */
class LocalDataReset(private val reset: suspend () -> Outcome<Unit>, private val scope: CoroutineScope) {
    /** Where the last reset stands. */
    enum class State { IDLE, RUNNING, INCOMPLETE }

    private val mutableState = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = mutableState.asStateFlow()
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        mutableState.value = State.RUNNING
        job = scope.launch {
            mutableState.value = if (reset() is Outcome.Failure) State.INCOMPLETE else State.IDLE
        }
    }

    /** A try to open the database begins: what the last reset left is no longer the news. */
    fun forget() {
        if (mutableState.value == State.INCOMPLETE) mutableState.value = State.IDLE
    }
}
