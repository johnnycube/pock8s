package io.github.johnnycube.pock8s.domain.usecase

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/**
 * Runs [block] against the session of [cluster], opening it if needed. A gate failure becomes one [onFailure] state.
 * When the session goes away while observed (eviction, lock, removal), the flow emits `SessionClosed` and resumes if
 * the session is opened again, so a screen never silently freezes on a dead session.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> ClusterSessions.flowIn(
    cluster: ClusterId,
    onFailure: (KubeFailure) -> T,
    block: (ClusterSession) -> Flow<T>,
): Flow<T> = flow {
    when (val opened = open(cluster)) {
        is Outcome.Failure -> emit(onFailure(opened.failure))
        is Outcome.Success -> emitAll(
            live.map { sessions -> sessions.firstOrNull { it.clusterId == cluster } }
                .distinctUntilChanged { old, new -> old === new }
                .transformLatest { session ->
                    if (session == null) emit(onFailure(KubeFailure.SessionClosed)) else emitAll(block(session))
                },
        )
    }
}
