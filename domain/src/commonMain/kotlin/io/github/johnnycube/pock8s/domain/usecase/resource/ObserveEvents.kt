package io.github.johnnycube.pock8s.domain.usecase.resource

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsQuery
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import io.github.johnnycube.pock8s.domain.usecase.forgettingAccessOnDenial
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Live events of a namespace, all namespaces or one object, newest first, optionally warnings only. Grouping by reason
 * is `EventsState.Ready.groups()`. Like lists, connectivity failures keep the last events with their age.
 */
@Inject
class ObserveEvents(
    private val sessions: ClusterSessions,
    private val clock: Clock,
) {
    operator fun invoke(cluster: ClusterId, query: EventsQuery): Flow<EventsState> = flow {
        var lastGood: List<KubeEvent> = emptyList()
        var unreachableSince: Instant? = null
        sessions.flowIn<EventsState>(cluster, { EventsState.Failed(it) }) { session ->
            session.events.watch(query.scope, query.involved)
                .forgettingAccessOnDenial(session, { (it as? EventsState.Forbidden)?.failure }, EventsState::Forbidden)
        }.collect { raw ->
            val next = when (raw) {
                is EventsState.Ready -> {
                    val shown = shape(raw.events, query)
                    lastGood = shown
                    unreachableSince = null
                    EventsState.Ready(shown)
                }
                is EventsState.Unreachable -> {
                    val since = unreachableSince ?: raw.since
                    unreachableSince = since
                    raw.copy(stale = shape(raw.stale, query).ifEmpty { lastGood }, since = since)
                }
                is EventsState.Failed -> if (raw.failure.isConnectivity) {
                    val since = unreachableSince ?: clock.now()
                    unreachableSince = since
                    EventsState.Unreachable(lastGood, since, raw.failure, reconnecting = false)
                } else {
                    raw
                }
                EventsState.Syncing, is EventsState.Forbidden -> raw
            }
            emit(next)
        }
    }

    private fun shape(events: List<KubeEvent>, query: EventsQuery): List<KubeEvent> = events
        .filter { !query.warningsOnly || it.type == EventType.WARNING }
        .sortedWith(compareBy(nullsLast(reverseOrder())) { it.lastSeen ?: it.firstSeen })
}
