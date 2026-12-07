package io.github.johnnycube.pock8s.domain.usecase

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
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

/**
 * The other direction: a list the cache holds a denial for and the server serves all the same. The denial is stale (an
 * admin granted the permission since), so the cache forgets the namespace and the kind picker takes the lock off.
 * This is why a restricted kind can be opened: the server is the one place that knows.
 */
internal fun Flow<ListState>.forgettingDenialOnSuccess(session: ClusterSession, namespace: String?, query: AccessQuery): Flow<ListState> =
    flow {
        var checked = false
        collect { state ->
            if (!checked && state is ListState.Ready) {
                checked = true
                if (session.accessCache.holdsDenial(namespace, query)) session.accessCache.invalidate(namespace)
            }
            emit(state)
        }
    }

/**
 * A 403 at runtime proves the cached permissions wrong: a role changed, or an unknown answer was shown as allowed. The
 * session's cache then forgets the denied namespace, so the next check asks the server again and the screens that
 * derived something from the rules (the kind picker, My Access) follow (spec, "RBAC-aware UI", runtime 403).
 *
 * Once per denial: a state repeated by a relist or a reconnect does not invalidate again.
 */
internal fun <T> Flow<T>.forgettingAccessOnDenial(
    session: ClusterSession,
    denial: (T) -> KubeFailure.Forbidden?,
    /** The state with the failure that says whom the request was denied to. */
    identified: (KubeFailure.Forbidden) -> T,
): Flow<T> = flow {
    var last: KubeFailure.Forbidden? = null
    collect { state ->
        val denied = denial(state)
        if (denied != null && denied != last) session.accessCache.invalidate(denied.namespace)
        last = denied
        emit(if (denied == null) state else identified(session.identified(denied)))
    }
}

/**
 * The denial with the subject it was made as. The port that reports a 403 does not know who the credential is; the
 * command an admin checks the denial with needs it (`KubectlCommand`). Asked of the session, which keeps the server's
 * answer; null stays null when the server will not say.
 */
internal suspend fun ClusterSession.identified(failure: KubeFailure.Forbidden): KubeFailure.Forbidden =
    if (failure.subject != null) failure else failure.copy(subject = access.subject())
