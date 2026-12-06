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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/**
 * Runs [block] against the session of [cluster], opening it if needed, and opens it again whenever the cluster's
 * [ClusterSessions.revisions] move: after an unlock, a login, a consent or a new CA pin. This is the one way cluster
 * screens recover from those, without a retry.
 *
 * - `VaultLocked` is a wait, not a failure: nothing is emitted, so a screen that collects again before the lock screen
 *   replaces it (the activity starts before the next frame) keeps its last state, and the unlock opens the session.
 *   Nothing is opened and no credential is read while locked.
 * - Every other gate failure becomes one [onFailure] state until the next revision or a new collection (retry).
 * - A session that goes away for another reason while observed (eviction, removal) emits `SessionClosed` and resumes
 *   if the session is opened again, so a screen never silently freezes on a dead session.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> ClusterSessions.flowIn(
    cluster: ClusterId,
    onFailure: (KubeFailure) -> T,
    block: (ClusterSession) -> Flow<T>,
): Flow<T> = revisions.map { it.of(cluster) }.distinctUntilChanged().transformLatest { revision ->
    when (val opened = open(cluster)) {
        is Outcome.Failure -> if (opened.failure != KubeFailure.VaultLocked) emit(onFailure(opened.failure))
        is Outcome.Success -> emitAll(
            live.map { sessions -> sessions.firstOrNull { it.clusterId == cluster } }
                .distinctUntilChanged { old, new -> old === new }
                .transformLatest { session ->
                    when {
                        session != null -> emitAll(block(session))
                        // A lock or a renewal closed it and moved the revision first: the outer flow opens it again.
                        revisions.value.of(cluster) != revision -> Unit
                        else -> emit(onFailure(KubeFailure.SessionClosed))
                    }
                },
        )
    }
}
