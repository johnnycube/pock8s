package io.github.johnnycube.pock8s.ui.metrics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ChartPoint
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageCapacity
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.copy_command
import io.github.johnnycube.pock8s.ui.resources.usage_against_allocatable
import io.github.johnnycube.pock8s.ui.resources.usage_against_limit
import io.github.johnnycube.pock8s.ui.resources.usage_against_request
import io.github.johnnycube.pock8s.ui.resources.usage_cell
import io.github.johnnycube.pock8s.ui.resources.usage_cell_short
import io.github.johnnycube.pock8s.ui.resources.usage_check
import io.github.johnnycube.pock8s.ui.resources.usage_cpu
import io.github.johnnycube.pock8s.ui.resources.usage_failed
import io.github.johnnycube.pock8s.ui.resources.usage_forbidden
import io.github.johnnycube.pock8s.ui.resources.usage_loading
import io.github.johnnycube.pock8s.ui.resources.usage_memory
import io.github.johnnycube.pock8s.ui.resources.usage_none
import io.github.johnnycube.pock8s.ui.resources.usage_note_unavailable
import io.github.johnnycube.pock8s.ui.resources.usage_pods
import io.github.johnnycube.pock8s.ui.resources.usage_skipped
import io.github.johnnycube.pock8s.ui.resources.usage_sparkline
import io.github.johnnycube.pock8s.ui.resources.usage_sparkline_one
import io.github.johnnycube.pock8s.ui.resources.usage_stale
import io.github.johnnycube.pock8s.ui.resources.usage_unavailable_discovery
import io.github.johnnycube.pock8s.ui.resources.usage_unavailable_not_allowed
import io.github.johnnycube.pock8s.ui.resources.usage_unavailable_not_answering
import io.github.johnnycube.pock8s.ui.resources.usage_unavailable_not_available
import io.github.johnnycube.pock8s.ui.resources.usage_unavailable_not_served
import io.github.johnnycube.pock8s.ui.resources.usage_unavailable_stale
import io.github.johnnycube.pock8s.ui.resources.usage_unavailable_title
import io.github.johnnycube.pock8s.ui.resources.usage_unavailable_unreadable
import io.github.johnnycube.pock8s.ui.speech.spokenAge
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenCpu
import io.github.johnnycube.pock8s.ui.speech.spokenMemory
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Usage as `kubectl top` writes it, so the two can be compared at a glance: CPU in whole millicores rounded up (`250m`),
 * memory in whole MiB rounded down (`980Mi`), a share as a whole percent rounded down, a CPU's of the millicores shown: `2m` of `10m` is
 * 20%, as `kubectl top node` counts it, and not the 11% of the 1.1 behind the 2.
 */
object UsageFormat {
    private const val NANOS_PER_MILLI = 1_000_000L
    private const val BYTES_PER_MIB = 1024L * 1024
    private const val PERCENT = 100

    /** Rounded up without adding first, so the largest value does not wrap round. */
    fun cpu(nanocores: Long): String =
        "${millicores(nanocores)}m"

    fun millicores(nanocores: Long): Long = nanocores / NANOS_PER_MILLI + if (nanocores % NANOS_PER_MILLI > 0) 1 else 0

    fun memory(bytes: Long): String = "${mebibytes(bytes)}Mi"

    fun mebibytes(bytes: Long): Long = bytes / BYTES_PER_MIB

    /**
     * The share of [capacity] that [used] is, or null for an unknown or empty capacity. Exact while `used * 100` fits a
     * [Long]; beyond that, which only a hostile or broken metrics-server reports, in floating point, which saturates at
     * [Long.MAX_VALUE] rather than dividing by zero or wrapping round.
     */
    fun percent(used: Long, capacity: Long?): Long? {
        val total = capacity?.takeIf { it > 0 } ?: return null
        if (used < 0) return null
        if (used <= Long.MAX_VALUE / PERCENT) return used * PERCENT / total
        return (used.toDouble() * PERCENT / total).toLong()
    }
}

/** The kubectl line a user checks an unavailable metrics API with; it names the APIService and says why it is not available. */
const val METRICS_CHECK: String = "kubectl get apiservice ${MetricsLimits.API_SERVICE}"

/** What a screen reader says for a list row's usage: `CPU 250 millicores, memory 980 mebibytes`. */
@Composable
fun usageCellText(usage: Usage): String =
    stringResource(Res.string.usage_cell, spokenCpu(usage.cpuNanocores), spokenMemory(usage.memoryBytes))

/** A row's usage where room is short: `250m CPU · 980Mi`. Its content description is [usageCellText]. */
@Composable
fun usageShortText(usage: Usage): String =
    stringResource(Res.string.usage_cell_short, UsageFormat.cpu(usage.cpuNanocores), UsageFormat.memory(usage.memoryBytes))

/**
 * One line for a list that says why its usage column is empty or old: metrics unavailable with the reason, the
 * permission it needs, a failed read, the age of the last good read, or the entries that could not be read. Null while it
 * loads and when the values are fresh and whole.
 */
@Composable
fun usageNoteText(state: UsageState, now: Instant): String? = when (state) {
    UsageState.Loading -> null
    is UsageState.Unavailable -> stringResource(Res.string.usage_note_unavailable, stringResource(reasonText(state.reason)))
    is UsageState.Forbidden -> stringResource(Res.string.usage_forbidden, state.failure.missingPermission())
    is UsageState.Failed -> stringResource(Res.string.usage_failed, failureText(state.failure))
    is UsageState.Ready -> state.stale?.let { stringResource(Res.string.usage_stale, formatAge(state.readAt, now), staleText(it)) }
        ?: state.skipped.takeIf { it > 0 }?.let { skippedText(it) }
}

/** Why the read after the values shown failed: an answer the decoder refused in the words of an unavailable one, else the failure. */
@Composable
private fun staleText(failure: KubeFailure): String = if (failure == UsageState.Ready.UNREADABLE) {
    stringResource(Res.string.usage_unavailable_unreadable)
} else {
    failureText(failure)
}

/** The entries metrics-server reported that could not be read: never zero, and no sum that leaves them out. */
@Composable
fun skippedText(skipped: Int): String = pluralStringResource(Res.plurals.usage_skipped, skipped, skipped)

/**
 * The usage of one object on its detail: CPU and memory with what they are measured against and a sparkline of the last
 * reads, or why there is none. Unavailable and forbidden are never shown as zero: they say why, with the kubectl line
 * to check it. Values stay on screen while a read fails, marked with the age of the last good read.
 *
 * Every value is text: the sparkline has a content description with its lowest, highest and current value, and nothing
 * depends on colour.
 */
@Composable
fun UsageSection(state: UsageState, capacity: UsageCapacity, now: Instant, onCopy: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag(USAGE_TAG), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (state) {
            UsageState.Loading -> Muted(stringResource(Res.string.usage_loading))
            is UsageState.Unavailable -> Unavailable(state, onCopy)
            is UsageState.Forbidden -> {
                WholeUntrustedText(stringResource(Res.string.usage_forbidden, state.failure.missingPermission()))
                state.failure.kubectl()?.let { command ->
                    CommandText(command)
                    TextAction(onClick = { onCopy(command) }) { CopyCheckLabel() }
                }
            }
            is UsageState.Failed -> UntrustedText(
                stringResource(Res.string.usage_failed, failureText(state.failure)),
                allowLineBreaks = true,
                maxLines = Int.MAX_VALUE,
            )
            is UsageState.Ready -> Ready(state, capacity, now)
        }
    }
}

@Composable
private fun Unavailable(state: UsageState.Unavailable, onCopy: (String) -> Unit) {
    Text(stringResource(Res.string.usage_unavailable_title), style = MaterialTheme.typography.titleSmall, color = Pock8sTheme.colors.text)
    Text(stringResource(reasonText(state.reason)), style = MaterialTheme.typography.bodyMedium)
    // The APIService's reason and message: the server's words.
    state.detail?.let { WholeUntrustedText(it, style = Pock8sTheme.type.monoSmall, color = Pock8sTheme.colors.textMuted) }
    Muted(stringResource(Res.string.usage_check))
    CommandText(METRICS_CHECK)
    TextAction(onClick = { onCopy(METRICS_CHECK) }) { Text(stringResource(Res.string.copy_command)) }
}

private fun reasonText(reason: MetricsUnavailable): StringResource = when (reason) {
    MetricsUnavailable.NOT_SERVED -> Res.string.usage_unavailable_not_served
    MetricsUnavailable.STALE -> Res.string.usage_unavailable_stale
    MetricsUnavailable.DISCOVERY_FAILED -> Res.string.usage_unavailable_discovery
    MetricsUnavailable.NOT_AVAILABLE -> Res.string.usage_unavailable_not_available
    MetricsUnavailable.NOT_ANSWERING -> Res.string.usage_unavailable_not_answering
    MetricsUnavailable.UNREADABLE -> Res.string.usage_unavailable_unreadable
    MetricsUnavailable.NOT_ALLOWED -> Res.string.usage_unavailable_not_allowed
}

@Composable
private fun Ready(state: UsageState.Ready, capacity: UsageCapacity, now: Instant) {
    val usage = state.usage.values.firstOrNull()
    if (usage == null) {
        // A value metrics-server sent that could not be read is not "no value yet".
        Muted(if (state.skipped > 0) skippedText(state.skipped) else stringResource(Res.string.usage_none))
    } else {
        val cpuName = stringResource(Res.string.usage_cpu)
        val memoryName = stringResource(Res.string.usage_memory)
        Measure(
            cpuName,
            usage.cpuNanocores,
            listOfNotNull(
                againstCpu(usage.cpuNanocores, capacity.cpuRequest, Res.string.usage_against_request),
                againstCpu(usage.cpuNanocores, capacity.cpuLimit, Res.string.usage_against_limit),
                againstCpu(usage.cpuNanocores, capacity.cpuAllocatable, Res.string.usage_against_allocatable),
            ),
            state.history.map { it.usage.cpuNanocores },
            UsageFormat::cpu,
            { spokenCpu(it) },
        )
        Measure(
            memoryName,
            usage.memoryBytes,
            listOfNotNull(
                againstMemory(usage.memoryBytes, capacity.memoryRequest, Res.string.usage_against_request),
                againstMemory(usage.memoryBytes, capacity.memoryLimit, Res.string.usage_against_limit),
                againstMemory(usage.memoryBytes, capacity.memoryAllocatable, Res.string.usage_against_allocatable),
            ),
            state.history.map { it.usage.memoryBytes },
            UsageFormat::memory,
            { spokenMemory(it) },
        )
    }
    state.pods?.let { Muted(pluralStringResource(Res.plurals.usage_pods, it, it)) }
    state.stale?.let { failure ->
        UntrustedText(
            stringResource(Res.string.usage_stale, formatAge(state.readAt, now), staleText(failure)),
            spoken = stringResource(Res.string.usage_stale, spokenAge(state.readAt, now), staleText(failure)),
            allowLineBreaks = true,
            maxLines = Int.MAX_VALUE,
            color = Pock8sTheme.colors.textMuted,
        )
    }
}

/** A line as it is drawn and as a screen reader says it. */
private data class Said(val drawn: String, val spoken: String)

/** Of the numbers on the screen, which are whole millicores. */
@Composable
private fun againstCpu(used: Long, capacity: Long?, text: StringResource): Said? {
    val share = UsageFormat.percent(UsageFormat.millicores(used), capacity?.let(UsageFormat::millicores)) ?: return null
    return against(share, text, UsageFormat.cpu(capacity ?: return null), spokenCpu(capacity))
}

@Composable
private fun againstMemory(used: Long, capacity: Long?, text: StringResource): Said? {
    val share = UsageFormat.percent(used, capacity) ?: return null
    return against(share, text, UsageFormat.memory(capacity ?: return null), spokenMemory(capacity))
}

@Composable
private fun against(share: Long, text: StringResource, drawn: String, spoken: String): Said =
    Said(stringResource(text, "$share%", drawn), stringResource(text, "$share%", spoken))

@Composable
private fun Measure(
    name: String,
    value: Long,
    against: List<Said>,
    history: List<Long>,
    format: (Long) -> String,
    spoken: @Composable (Long) -> String,
) {
    val text: @Composable () -> Unit = {
        Text(
            "$name ${format(value)}",
            Modifier.spokenAs("$name ${spoken(value)}"),
            style = MaterialTheme.typography.bodyLarge,
            color = Pock8sTheme.colors.text,
        )
        against.forEach { Muted(it.drawn, Modifier.spokenAs(it.spoken)) }
    }
    val line: @Composable (Modifier) -> Unit = { modifier ->
        if (history.isNotEmpty()) {
            val description = if (history.size == 1) {
                stringResource(Res.string.usage_sparkline_one, name, spoken(history.single()))
            } else {
                stringResource(
                    Res.string.usage_sparkline,
                    name,
                    history.size.toString(),
                    spoken(history.min()),
                    spoken(history.max()),
                    spoken(history.last()),
                )
            }
            Sparkline(evenLine(history), description, modifier.width(SPARKLINE_WIDTH).height(32.dp))
        }
    }
    // With a large font the text needs the whole width; the line then goes under it.
    if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            text()
            line(Modifier)
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { text() }
            line(Modifier)
        }
    }
}

/** One point of a line: [at] is its place from the left edge, 0, to the right one, 1. */
data class LinePoint(val at: Float, val value: Long)

/** [values] side by side at even distances, the latest at the right edge: reads that follow each other. */
fun evenLine(values: List<Long>): List<List<LinePoint>> {
    if (values.isEmpty()) return emptyList()
    val last = values.lastIndex
    return listOf(values.mapIndexed { index, value -> LinePoint(if (last == 0) 1f else index / last.toFloat(), value) })
}

/**
 * [points] where their time puts them in the [range] that ends at [until], in as many lines as there are stretches without
 * a gap: a pod that started five minutes ago takes the last twelfth of the hour, and minutes nobody measured stay empty
 * instead of being bridged. A gap is more than one and a half times [step], so a point that comes a little late is none.
 */
fun lineOverTime(
    points: List<ChartPoint>,
    until: Instant,
    range: Duration = PrometheusLimits.RANGE,
    step: Duration = PrometheusLimits.STEP,
): List<List<LinePoint>> {
    val from = until - range
    val lines = mutableListOf<MutableList<LinePoint>>()
    points.forEachIndexed { index, point ->
        val gap = index == 0 || point.at - points[index - 1].at > step * GAP_STEPS
        if (gap) lines += mutableListOf<LinePoint>()
        lines.last() += LinePoint(((point.at - from) / range).toFloat().coerceIn(0f, 1f), point.value)
    }
    return lines
}

private const val GAP_STEPS = 1.5

/**
 * A small chart of [lines], oldest left, from zero at the bottom to the highest value at the top. A line of a single point
 * is a dot, and the latest point of all has one. [description] says in words what it shows, for screen readers; the values
 * around it say it on screen.
 */
@Composable
fun Sparkline(lines: List<List<LinePoint>>, description: String, modifier: Modifier = Modifier) {
    val color = Pock8sTheme.colors.text
    val floor = Pock8sTheme.colors.line
    Canvas(modifier.padding(vertical = 2.dp).semantics { contentDescription = description }.testTag(SPARKLINE_TAG)) {
        val stroke = 1.5.dp.toPx()
        drawLine(floor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        val top = (lines.maxOfOrNull { line -> line.maxOf { it.value } } ?: return@Canvas).coerceAtLeast(1).toFloat()
        fun place(point: LinePoint) = Offset(size.width * point.at, size.height - (size.height - stroke) * (point.value / top))
        lines.forEachIndexed { index, line ->
            val places = line.map(::place)
            val path = Path().apply {
                moveTo(places.first().x, places.first().y)
                places.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (line.size == 1 || index == lines.lastIndex) drawCircle(color, radius = stroke * 1.5f, center = places.last())
        }
    }
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
}

private val SPARKLINE_WIDTH = 120.dp
private const val STACKED_FONT_SCALE = 1.5f

const val USAGE_TAG: String = "usage"
const val SPARKLINE_TAG: String = "usage-sparkline"
