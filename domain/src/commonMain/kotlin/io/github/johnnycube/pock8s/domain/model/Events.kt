package io.github.johnnycube.pock8s.domain.model

import kotlin.time.Instant

enum class EventType {
    NORMAL,
    WARNING,

    /** Any other value the server sends. Shown as it is, never dropped. */
    OTHER,
}

data class KubeEvent(
    /** uid of the Event object, stable across updates of its count. */
    val key: String,
    val involved: ObjectRef,
    val type: EventType,
    val reason: String,
    val message: String,
    val count: Int = 1,
    val firstSeen: Instant? = null,
    val lastSeen: Instant? = null,
    /** Reporting controller or component, for example `kubelet`. */
    val source: String? = null,
)

/** Repeated events of one object with the same reason, shown as one line with count and last seen. */
data class EventGroup(
    val involved: ObjectRef,
    val reason: String,
    val type: EventType,
    val count: Int,
    val lastSeen: Instant?,
    val latestMessage: String,
)

/** Which events to show. [involved] narrows the stream to one object, which is how the detail view's Events tab works. */
data class EventsQuery(
    val scope: NamespaceScope,
    val involved: ObjectRef? = null,
    val warningsOnly: Boolean = false,
)

sealed interface EventsState {
    data object Syncing : EventsState

    /** Newest first. */
    data class Ready(val events: List<KubeEvent>) : EventsState {
        fun groups(): List<EventGroup> = EventGrouping.group(events)
    }

    data class Forbidden(val failure: KubeFailure.Forbidden) : EventsState

    /** See [ListState.Unreachable], also for [reconnecting]. */
    data class Unreachable(
        val stale: List<KubeEvent>,
        val since: Instant,
        val cause: KubeFailure,
        val reconnecting: Boolean = true,
    ) : EventsState

    data class Failed(val failure: KubeFailure) : EventsState
}

object EventGrouping {
    /** Groups by object, reason and type; newest group first. Counts add up the server's own counts. */
    fun group(events: List<KubeEvent>): List<EventGroup> = events
        .groupBy { Triple(it.involved, it.reason, it.type) }
        .map { (key, members) ->
            val latest = members.maxWith(compareBy(nullsFirst<Instant>()) { it.lastSeen ?: it.firstSeen })
            EventGroup(
                involved = key.first,
                reason = key.second,
                type = key.third,
                count = members.sumOf { it.count },
                lastSeen = latest.lastSeen ?: latest.firstSeen,
                latestMessage = latest.message,
            )
        }
        .sortedWith(compareBy(nullsLast(reverseOrder())) { it.lastSeen })
}
