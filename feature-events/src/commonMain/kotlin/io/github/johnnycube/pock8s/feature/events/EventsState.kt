package io.github.johnnycube.pock8s.feature.events

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.ui.speech.Connection
import kotlin.time.Instant

/** What the event stream of one cluster and namespace draws. */
@Immutable
data class EventsScreenState(
    /** Which cluster it is, also when its code changes. The id is never drawn or read out. */
    val clusterId: ClusterId,
    /** The cluster's short code; null while it is not known, as after a restore. */
    val cluster: String?,
    val scope: NamespaceScope,
    val phase: EventsPhase = EventsPhase.Syncing,
    val rows: List<EventRow> = emptyList(),
    val grouped: Boolean = true,
    val warningsOnly: Boolean = false,
    /** Events (not groups) in the stream before the warning filter, for the chip and the filtered-empty state. */
    val total: Int = 0,
    val warnings: Int = 0,
    val now: Instant = Instant.DISTANT_PAST,
) {
    /**
     * What the stream does or waits for, for the activity bar: the first sync and a relist ([EventsPhase.Syncing]), or a
     * watch that reconnects on its own. A running watch is [EventsPhase.Ready] and idle.
     */
    val activity: EventsActivity?
        get() = when (val phase = phase) {
            EventsPhase.Syncing -> EventsActivity.LOADING
            is EventsPhase.Unreachable -> if (phase.reconnecting) EventsActivity.RECONNECTING else null
            else -> null
        }

    /** For a screen reader, with events on the screen: what the cluster last sent, or what it sends now. */
    val connection: Connection?
        get() = when (phase) {
            EventsPhase.Ready -> Connection.LIVE
            is EventsPhase.Unreachable -> Connection.LOST.takeIf { total > 0 }
            else -> null
        }

    val content: EventsContent
        get() = when (phase) {
            EventsPhase.Syncing -> EventsContent.Syncing
            is EventsPhase.Forbidden -> EventsContent.Forbidden
            is EventsPhase.Failed -> EventsContent.Failed
            is EventsPhase.Unreachable, EventsPhase.Ready -> when {
                rows.isNotEmpty() -> EventsContent.Rows
                total > 0 -> EventsContent.FilteredEmpty
                phase is EventsPhase.Unreachable -> EventsContent.UnreachableNoData
                else -> EventsContent.Empty
            }
        }
}

enum class EventsContent { Rows, Syncing, Empty, FilteredEmpty, Forbidden, UnreachableNoData, Failed }

/** See [EventsScreenState.activity]. */
enum class EventsActivity { LOADING, RECONNECTING }

sealed interface EventsPhase {
    data object Syncing : EventsPhase

    data object Ready : EventsPhase

    data class Forbidden(val failure: KubeFailure.Forbidden) : EventsPhase

    /** Stale rows stay with the age of the outage. */
    data class Unreachable(val since: Instant, val cause: KubeFailure, val reconnecting: Boolean = true) : EventsPhase

    data class Failed(val failure: KubeFailure) : EventsPhase
}

/** One line: a group of repeated events, or a single event when grouping is off. */
@Immutable
data class EventRow(
    /** Stable across updates: involved object, reason and type for a group; built on the Event's uid for a single event. */
    val key: String,
    val involved: ObjectRef,
    val type: EventType,
    val reason: String,
    val count: Int,
    val lastSeen: Instant?,
    val message: String,
    val source: String? = null,
)

sealed interface EventsIntent {
    data object ToggleWarnings : EventsIntent

    data object ToggleGrouped : EventsIntent

    data class OpenInvolved(val ref: ObjectRef) : EventsIntent

    data object Retry : EventsIntent

    /** Opens the screen that resolves the failure shown: the login or the server trust. */
    data object Resolve : EventsIntent
}
