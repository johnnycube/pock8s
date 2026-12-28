package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogPhase
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogTarget
import kotlin.time.Instant

/** What the log viewer draws. Lines live in memory only; nothing of [rows] is ever saved. */
@Immutable
data class LogsScreenState(
    /** The cluster's short code; null while it is not known, as after a restore. */
    val cluster: String?,
    val target: LogTarget,
    val previous: Boolean = false,
    val timestamps: Boolean = false,
    /** The user's choice. Null follows the window: on in compact, off in medium and expanded. */
    val wrap: Boolean? = null,
    val filter: String = "",
    val following: Boolean = true,
    val phase: LogPhase = LogPhase.Resolving,
    val sources: List<SourceItem> = emptyList(),
    /** Lines and markers to draw: shown sources only, filtered, oldest first. */
    val rows: List<LogRow> = emptyList(),
    /** Lines of shown sources before the text filter, to tell "nothing matches" from "nothing yet". */
    val shownLines: Int = 0,
    /** Lines that arrived after follow paused, among [rows]. */
    val newLines: Int = 0,
    val maxSources: Int = LogLimits().maxSources,
    /** The line in the sheet. A copy, so it stays readable when the ring pushes it out. */
    val selected: LogRow.Line? = null,
    /** The source list as a sheet, on windows without the side pane. */
    val sourcesOpen: Boolean = false,
    val notice: LogsNotice? = null,
    /** How long the follow asks again on its own for a previous log that is not available yet, in whole minutes. */
    val notYetMinutes: Int = LogLimits().notYetFor.inWholeMinutes.toInt(),
) {
    /** A previous log that is not available yet is still asked for on its own; after the bound only Retry asks again. */
    val retryingPrevious: Boolean get() = sources.any { it.followed && it.condition == SourceCondition.NOT_YET }

    /** More than one source: lines carry their source's tag and the source chips appear. */
    val multiSource: Boolean get() = sources.size > 1

    val overCap: Int get() = sources.count { it.condition == SourceCondition.OVER_CAP }

    val followed: Int get() = sources.count { it.followed }

    val lineRows: Int get() = rows.count { it is LogRow.Line }

    val failed: List<SourceItem> get() = sources.filter { it.condition == SourceCondition.FAILED }

    /** The sources without a previous log, which is no failure: there is nothing to read, and nothing a retry could change. */
    val withoutPrevious: List<SourceItem> get() = sources.filter { it.condition == SourceCondition.NO_PREVIOUS }

    val content: LogsContent
        get() {
            val phase = phase
            if (shownLines > 0) return if (lineRows > 0) LogsContent.LINES else LogsContent.FILTERED_EMPTY
            if (phase is LogPhase.Failed) return contentOf(phase.failure)
            if (phase == LogPhase.Resolving) return LogsContent.LOADING
            if (sources.isEmpty()) return LogsContent.NO_SOURCES
            val active = sources.filter { it.followed }
            if (active.isEmpty()) {
                return if (sources.any { it.condition == SourceCondition.HIDDEN }) LogsContent.ALL_HIDDEN else LogsContent.NO_SOURCES
            }
            // An ended log and one that never was have nothing more to say, so what the others wait for or failed with decides.
            val pending = active.filter { it.condition != SourceCondition.COMPLETE && it.condition != SourceCondition.NO_PREVIOUS }
            return when {
                pending.isEmpty() && withoutPrevious.isNotEmpty() -> LogsContent.NO_PREVIOUS
                pending.isEmpty() -> LogsContent.EMPTY_LOG
                // Before "no lines": a previous log that is still to come says why it is missing.
                pending.any { it.condition == SourceCondition.NOT_YET } -> LogsContent.PREVIOUS_NOT_YET
                pending.any { it.condition == SourceCondition.STREAMING } -> LogsContent.NO_LINES
                pending.all { it.condition == SourceCondition.FAILED } -> contentOf(pending.first().failure)
                pending.any { it.condition == SourceCondition.WAITING } -> LogsContent.WAITING
                else -> LogsContent.LOADING
            }
        }

    /**
     * What the screen waits for, for the activity bar: opening the log (the target's pods, the first answer of the
     * streams), and streams that reconnect on their own while lines are shown. A container that waits to start, a
     * finished or failed stream wait for the cluster or for Retry, and say so in words instead.
     */
    val activity: LogsActivity?
        get() = when {
            content == LogsContent.LOADING -> LogsActivity.LOADING
            content == LogsContent.LINES || content == LogsContent.FILTERED_EMPTY ->
                LogsActivity.RECONNECTING.takeIf { sources.any { it.condition == SourceCondition.RECONNECTING } }
            else -> null
        }

    /** The failure the content shows: the target's, or the first stopped source's when every source stopped. */
    val failure: LogFailure?
        get() = (phase as? LogPhase.Failed)?.failure
            ?: sources.firstOrNull { it.followed && it.condition != SourceCondition.NO_PREVIOUS && it.failure != null }?.failure

    /**
     * The failure on screen that only the user can resolve ([KubeFailure.resolution]): an expired login or a changed
     * server certificate, of the follow itself or of a stream. A retry would fail the same way, so the screen offers
     * the login or the server trust instead.
     */
    val resolvable: KubeFailure?
        get() = (listOf((phase as? LogPhase.Failed)?.failure) + sources.filter { it.followed }.map { it.failure })
            .firstNotNullOfOrNull { it?.kube?.takeIf { failure -> failure.resolution != null } }

    private fun contentOf(failure: LogFailure?): LogsContent = when (failure) {
        is LogFailure.Forbidden -> LogsContent.FORBIDDEN
        LogFailure.NoPreviousContainer -> LogsContent.NO_PREVIOUS
        is LogFailure.ConnectionLost -> LogsContent.CONNECTION_LOST
        LogFailure.NotFound -> LogsContent.NOT_FOUND
        is LogFailure.WaitingToStart -> LogsContent.WAITING
        LogFailure.PreviousNotAvailableYet -> LogsContent.PREVIOUS_NOT_YET
        LogFailure.NotRetrievable, is LogFailure.Other, null -> LogsContent.FAILED
    }
}

/** The cluster's failure behind a log failure, where there is one. */
internal val LogFailure.kube: KubeFailure?
    get() = when (this) {
        is LogFailure.Forbidden -> failure
        is LogFailure.ConnectionLost -> cause
        is LogFailure.Other -> failure
        LogFailure.NoPreviousContainer, LogFailure.PreviousNotAvailableYet, LogFailure.NotRetrievable, LogFailure.NotFound,
        is LogFailure.WaitingToStart,
        -> null
    }

/** See [LogsScreenState.activity]. */
enum class LogsActivity { LOADING, RECONNECTING }

enum class LogsContent {
    LINES,
    FILTERED_EMPTY,
    LOADING,
    NO_LINES,
    EMPTY_LOG,
    NO_SOURCES,
    ALL_HIDDEN,
    WAITING,
    FORBIDDEN,
    NO_PREVIOUS,
    PREVIOUS_NOT_YET,
    CONNECTION_LOST,
    NOT_FOUND,
    FAILED,
}

/** How a source looks wherever it appears: a two-character tag and a colour, both fixed for the life of the follow. */
@Immutable
data class SourceStyle(val tag: String, val colour: Int)

/** One container of one pod, as the chips and the source list show it. */
@Immutable
data class SourceItem(
    val source: LogSource,
    val style: SourceStyle,
    /** The shortest name that tells the sources apart: the container in one pod, the pod for one container. */
    val label: String,
    val condition: SourceCondition,
    val init: Boolean = false,
    /** Why it stopped or waits. */
    val failure: LogFailure? = null,
) {
    /** Streamed, or meant to be: not hidden, not over the cap, its pod not gone. */
    val followed: Boolean
        get() = condition != SourceCondition.HIDDEN && condition != SourceCondition.OVER_CAP && condition != SourceCondition.REMOVED

    /** Ticked in the chips and the source list: followed, or a removed pod's source whose lines stay. */
    val checked: Boolean get() = condition != SourceCondition.HIDDEN && condition != SourceCondition.OVER_CAP
}

enum class SourceCondition {
    CONNECTING,
    STREAMING,
    RECONNECTING,
    WAITING,
    NOT_YET,
    NO_PREVIOUS,
    COMPLETE,
    REMOVED,
    FAILED,
    HIDDEN,
    OVER_CAP,
}

/** One row of the log: a line of a container, or a marker the follow added. [key] is the buffer position. */
@Immutable
sealed interface LogRow {
    val key: Long

    /** The source's look; null for markers about a whole pod or the whole follow. */
    val style: SourceStyle?

    data class Line(override val key: Long, val line: LogLine, override val style: SourceStyle?) : LogRow

    data class Marker(
        override val key: Long,
        val marker: LogMarker,
        val source: LogSource?,
        val pod: String?,
        val at: Instant,
        override val style: SourceStyle?,
    ) : LogRow
}

sealed interface LogsNotice {
    /** The user tried to show one more source than the cap allows. */
    data object CapReached : LogsNotice
}

sealed interface LogsIntent {
    data class FilterChanged(val text: String) : LogsIntent

    /** Show a hidden or over-cap source, or hide a shown one. */
    data class ToggleSource(val source: LogSource) : LogsIntent

    data object ToggleTimestamps : LogsIntent

    data object TogglePrevious : LogsIntent

    /** [wrapping] is what the screen draws now, which follows the window until the user chooses. */
    data class ToggleWrap(val wrapping: Boolean) : LogsIntent

    /** The user scrolled away from the newest line. */
    data object Pause : LogsIntent

    /** Back to the newest line: the pill, or scrolling to the end. */
    data object Follow : LogsIntent

    data class OpenLine(val row: LogRow.Line) : LogsIntent

    data object CloseLine : LogsIntent

    data object OpenSources : LogsIntent

    data object CloseSources : LogsIntent

    data object DismissNotice : LogsIntent

    data object Retry : LogsIntent

    /** Resolves the failure shown ([LogsScreenState.resolvable]): the login, the server trust, or local network access in place. */
    data object Resolve : LogsIntent
}
