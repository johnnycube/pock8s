package io.github.johnnycube.pock8s.domain.usecase.resource

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import io.github.johnnycube.pock8s.domain.usecase.forgettingAccessOnDenial
import io.github.johnnycube.pock8s.domain.usecase.forgettingDenialOnSuccess
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The live list of any kind, unknown CRDs included. Resolves the kind through discovery, so a route saved with only a
 * group and kind still opens after a version change, and uses the effective scope (cluster-scoped kinds ignore the
 * namespace chip).
 *
 * Unreachable is a normal mobile state: after a connectivity failure the last good rows stay on screen with the time
 * the cluster became unreachable, instead of being replaced by an error. Owner filtering happens here because the API
 * server cannot filter by owner.
 */
@Inject
class ObserveResourceList(
    private val sessions: ClusterSessions,
    private val clock: Clock,
) {
    /**
     * [keep] is what a descriptor reads of each row (`ObserveDescribedList`); a Secret's rows keep nothing. Each element of
     * [refreshes] lists a kind that cannot be watched again now ([ResourcePort.refresh]); a watched list ignores it.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(
        cluster: ClusterId,
        query: ListQuery,
        keep: Set<ObjectPath> = emptySet(),
        refreshes: Flow<Unit> = emptyFlow(),
    ): Flow<ListState> =
        sessions.flowIn<ListState>(cluster, { ListState.Failed(it) }) { session ->
            session.discovery.catalog()
                .map { discovery -> resolve(discovery, query) }
                .distinctUntilChanged()
                .flatMapLatest { resolved ->
                    when (resolved) {
                        null -> flowOf(ListState.Syncing())
                        is Outcome.Failure -> flowOf(ListState.Failed(resolved.failure))
                        // A kind the server does not list (TokenReview, Binding): said so, and nothing is asked.
                        is Outcome.Success -> if (!resolved.value.canList) {
                            flowOf(ListState.Failed(KubeFailure.NotAllowed(LIST, resolved.value.kind)))
                        } else {
                            val type = resolved.value
                            val scope = NamespaceScope.effective(type, query.scope)
                            val kept = if (type.groupKind == GroupKind.SECRET) emptySet() else keep
                            val states = session.resources.watchTable(type, scope, query.selectors, kept).forgettingDenialOnSuccess(
                                session,
                                (scope as? NamespaceScope.Named)?.name,
                                ActionPermissions.of(ActionVerb.LIST, type),
                            )
                            channelFlow {
                                launch { refreshes.collect { session.resources.refresh(type, scope, query.selectors) } }
                                states.collect { send(it) }
                            }
                        }
                    }
                }
                .forgettingAccessOnDenial(session, { (it as? ListState.Forbidden)?.failure }, ListState::Forbidden)
        }.keepLastGood(query.ownerUid)

    private fun resolve(discovery: DiscoveryState, query: ListQuery): Outcome<ResourceType>? = when (discovery) {
        DiscoveryState.Loading -> null
        is DiscoveryState.Failed -> Outcome.Failure(discovery.failure)
        is DiscoveryState.Ready -> discovery.catalog.find(query.kind)?.let { Outcome.Success(it) }
            ?: Outcome.Failure(KubeFailure.UnknownKind(query.kind.toString()))
    }

    private fun Flow<ListState>.keepLastGood(ownerUid: String?): Flow<ListState> = flow {
        var lastGood: ResourceTable? = null
        var unreachableSince: Instant? = null
        collect { raw ->
            val state = raw.filterOwner(ownerUid)
            val next = when (state) {
                is ListState.Ready -> {
                    lastGood = state.table
                    unreachableSince = null
                    state
                }
                is ListState.Syncing -> ListState.Syncing(state.previous ?: lastGood)
                is ListState.Unreachable -> {
                    val since = unreachableSince ?: state.since
                    unreachableSince = since
                    state.copy(stale = state.stale ?: lastGood, since = since)
                }
                // A failed flow does not retry: the data is kept as for a lost connection, but nothing reconnects.
                is ListState.Failed -> if (state.failure.isConnectivity) {
                    val since = unreachableSince ?: clock.now()
                    unreachableSince = since
                    ListState.Unreachable(lastGood, since, state.failure, reconnecting = false)
                } else {
                    state
                }
                is ListState.Forbidden -> state
            }
            emit(next)
        }
    }

    private companion object {
        const val LIST = "list"
    }

    private fun ListState.filterOwner(ownerUid: String?): ListState {
        if (ownerUid == null) return this
        fun ResourceTable.owned() = copy(rows = rows.filter { row -> row.owners.any { it.uid == ownerUid } })
        return when (this) {
            is ListState.Ready -> copy(table = table.owned())
            is ListState.Syncing -> ListState.Syncing(previous?.owned())
            is ListState.Unreachable -> copy(stale = stale?.owned())
            is ListState.Forbidden, is ListState.Failed -> this
        }
    }
}
