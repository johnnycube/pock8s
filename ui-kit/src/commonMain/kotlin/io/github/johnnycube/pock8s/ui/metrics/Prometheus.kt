package io.github.johnnycube.pock8s.ui.metrics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.NoAnswerReason
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusChart
import io.github.johnnycube.pock8s.domain.model.PrometheusDenial
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.prometheus_chart
import io.github.johnnycube.pock8s.ui.resources.prometheus_do_not_show_again
import io.github.johnnycube.pock8s.ui.resources.prometheus_empty
import io.github.johnnycube.pock8s.ui.resources.prometheus_empty_restarts
import io.github.johnnycube.pock8s.ui.resources.prometheus_failed
import io.github.johnnycube.pock8s.ui.resources.prometheus_loading
import io.github.johnnycube.pock8s.ui.resources.prometheus_may_not_look
import io.github.johnnycube.pock8s.ui.resources.prometheus_may_not_look_title
import io.github.johnnycube.pock8s.ui.resources.prometheus_may_not_read
import io.github.johnnycube.pock8s.ui.resources.prometheus_may_not_read_title
import io.github.johnnycube.pock8s.ui.resources.prometheus_no_answer_title
import io.github.johnnycube.pock8s.ui.resources.prometheus_not_found
import io.github.johnnycube.pock8s.ui.resources.prometheus_not_found_title
import io.github.johnnycube.pock8s.ui.resources.prometheus_not_set_up
import io.github.johnnycube.pock8s.ui.resources.prometheus_not_set_up_title
import io.github.johnnycube.pock8s.ui.resources.prometheus_open_settings
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_no_endpoints
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_not_prometheus
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_port_not_found
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_rejected
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_rejected_auth
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_rejected_path
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_service_not_found
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_timeout
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_unreachable
import io.github.johnnycube.pock8s.ui.resources.prometheus_query_error
import io.github.johnnycube.pock8s.ui.resources.prometheus_query_error_code
import io.github.johnnycube.pock8s.ui.resources.prometheus_query_error_type
import io.github.johnnycube.pock8s.ui.resources.prometheus_range
import io.github.johnnycube.pock8s.ui.resources.prometheus_restarts
import io.github.johnnycube.pock8s.ui.resources.prometheus_set_up
import io.github.johnnycube.pock8s.ui.resources.prometheus_several
import io.github.johnnycube.pock8s.ui.resources.prometheus_several_more
import io.github.johnnycube.pock8s.ui.resources.prometheus_several_title
import io.github.johnnycube.pock8s.ui.resources.prometheus_skipped
import io.github.johnnycube.pock8s.ui.resources.prometheus_source
import io.github.johnnycube.pock8s.ui.resources.prometheus_source_found
import io.github.johnnycube.pock8s.ui.resources.prometheus_unreadable
import io.github.johnnycube.pock8s.ui.resources.usage_cpu
import io.github.johnnycube.pock8s.ui.resources.usage_memory
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenCpu
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.speech.spokenMemory
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/**
 * Where a screen gets the Prometheus charts from: `ObservePrometheus` and `DismissPrometheusWarning` in the app, scripted
 * in tests. The screen collects [observe] only while it is on display.
 */
interface PrometheusFeed {
    fun observe(cluster: ClusterId, target: UsageTarget): Flow<PrometheusState>

    /** Hides the warning of this cause for the cluster; its settings bring it back. */
    suspend fun dismiss(cluster: ClusterId, warning: PrometheusWarning): Outcome<Unit>
}

/**
 * The Prometheus charts of one object, or why there are none, with the way to the cluster's settings. Each chart says its
 * own state: values with the latest, lowest and highest as text, no data, or a query Prometheus refused. Every value is
 * text; the line has a content description and nothing depends on colour. The Service's name is the cluster's text, shown
 * whole, and always there: the charts are only as good as the Service they come from.
 */
@Composable
fun PrometheusSection(
    state: PrometheusState,
    onOpenSettings: () -> Unit,
    onDismiss: (PrometheusWarning) -> Unit,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state == PrometheusState.Hidden) return
    Column(modifier.fillMaxWidth().testTag(PROMETHEUS_TAG), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (state) {
            PrometheusState.Loading -> Muted(stringResource(Res.string.prometheus_loading))
            PrometheusState.Hidden -> Unit
            is PrometheusState.Warning -> Warning(state, onOpenSettings, onDismiss, onCopy)
            is PrometheusState.Failed -> UntrustedText(
                stringResource(Res.string.prometheus_failed, failureText(state.failure)),
                allowLineBreaks = true,
                maxLines = Int.MAX_VALUE,
            )
            is PrometheusState.Ready -> {
                val source = if (state.how == FoundBy.CUSTOM) Res.string.prometheus_source else Res.string.prometheus_source_found
                WholeUntrustedText(
                    stringResource(source, state.endpoint.label),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                )
                SettingsAction(Res.string.prometheus_open_settings, onOpenSettings)
                state.charts.forEach { Chart(it, state.readAt) }
            }
        }
    }
}

@Composable
private fun Warning(
    state: PrometheusState.Warning,
    onOpenSettings: () -> Unit,
    onDismiss: (PrometheusWarning) -> Unit,
    onCopy: (String) -> Unit,
) {
    Surface(
        color = Pock8sTheme.colors.raised,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag(PROMETHEUS_WARNING_TAG),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) {
            Icon(
                Pock8sIcons.Insecure,
                contentDescription = null,
                tint = Pock8sTheme.colors.status(HealthState.WARNING),
                modifier = Modifier.size(20.dp.scaledLikeText()),
            )
            Column(Modifier.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PrometheusWarningText(state.detection, onCopy)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsAction(Res.string.prometheus_set_up, onOpenSettings)
                    state.detection.warning?.takeIf { state.dismissible }?.let { warning ->
                        TextAction(
                            onClick = { onDismiss(warning) },
                            modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(PROMETHEUS_DISMISS_TAG),
                        ) { Text(stringResource(Res.string.prometheus_do_not_show_again)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsAction(label: StringResource, onClick: () -> Unit) {
    TextAction(onClick, Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(PROMETHEUS_SETTINGS_TAG)) {
        Text(stringResource(label))
    }
}

/**
 * Why there are no charts, for the detail and the cluster's settings alike: a title that is a heading, a sentence, and for
 * a missing permission the line an admin checks it with. Nothing for a detection that is no warning.
 */
@Composable
fun PrometheusWarningText(detection: PrometheusDetection, onCopy: (String) -> Unit) {
    when (detection) {
        is PrometheusDetection.Found, is PrometheusDetection.Unknown -> Unit
        PrometheusDetection.NotInstalled -> {
            Title(Res.string.prometheus_not_found_title)
            Sentence(stringResource(Res.string.prometheus_not_found))
        }
        PrometheusDetection.NotSetUp -> {
            Title(Res.string.prometheus_not_set_up_title)
            Sentence(stringResource(Res.string.prometheus_not_set_up))
        }
        is PrometheusDetection.Ambiguous -> {
            Title(Res.string.prometheus_several_title)
            val text = if (detection.more) Res.string.prometheus_several_more else Res.string.prometheus_several
            Sentence(stringResource(text, detection.candidates.size.toString()))
        }
        is PrometheusDetection.NotAllowed -> {
            val denial = detection.what
            val permission = denial.failure.missingPermission()
            when (denial) {
                is PrometheusDenial.ListServices -> {
                    Title(Res.string.prometheus_may_not_look_title)
                    Sentence(stringResource(Res.string.prometheus_may_not_look, permission))
                }
                is PrometheusDenial.Proxy -> {
                    Title(Res.string.prometheus_may_not_read_title)
                    Sentence(stringResource(Res.string.prometheus_may_not_read, denial.endpoint.label, permission))
                }
            }
            denial.failure.kubectl()?.let { command ->
                CommandText(command)
                TextAction(onClick = { onCopy(command) }, modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget)) {
                    CopyCheckLabel()
                }
            }
        }
        is PrometheusDetection.NoAnswer -> {
            Title(Res.string.prometheus_no_answer_title)
            WholeUntrustedText(detection.endpoint.label, style = Pock8sTheme.type.monoSmall, color = Pock8sTheme.colors.textMuted)
            Sentence(
                when (val why = detection.why) {
                    is NoAnswerReason.Proxy -> stringResource(problemText(why.problem))
                    is NoAnswerReason.Rejected -> rejectedText(why.code)
                    NoAnswerReason.NotPrometheus -> stringResource(Res.string.prometheus_problem_not_prometheus)
                },
            )
        }
    }
}

@Composable
private fun Title(title: StringResource) = Text(
    stringResource(title),
    style = MaterialTheme.typography.titleSmall,
    color = Pock8sTheme.colors.text,
    modifier = Modifier.semantics { heading() },
)

/** May hold a name of the cluster, so it is escaped and shown whole. */
@Composable
private fun Sentence(text: String) = WholeUntrustedText(text, Modifier.spokenInRow(text), style = MaterialTheme.typography.bodyMedium)

private fun problemText(problem: ProxyProblem) = when (problem) {
    ProxyProblem.SERVICE_NOT_FOUND -> Res.string.prometheus_problem_service_not_found
    ProxyProblem.PORT_NOT_FOUND -> Res.string.prometheus_problem_port_not_found
    ProxyProblem.NO_ENDPOINTS -> Res.string.prometheus_problem_no_endpoints
    ProxyProblem.UNREACHABLE -> Res.string.prometheus_problem_unreachable
    ProxyProblem.TIMEOUT -> Res.string.prometheus_problem_timeout
}

/** A measure's value as `kubectl top` writes CPU and memory, a count as a number. */
fun chartValue(measure: PrometheusMeasure, value: Long): String = when (measure) {
    PrometheusMeasure.CPU -> UsageFormat.cpu(value)
    PrometheusMeasure.MEMORY -> UsageFormat.memory(value)
    PrometheusMeasure.RESTARTS -> value.toString()
}

/** [chartValue] as a screen reader says it: with its unit in words. */
@Composable
private fun spokenChartValue(measure: PrometheusMeasure, value: Long): String = when (measure) {
    PrometheusMeasure.CPU -> spokenCpu(value)
    PrometheusMeasure.MEMORY -> spokenMemory(value)
    PrometheusMeasure.RESTARTS -> value.toString()
}

/** An answer with an HTTP status: where to look depends on the status, so each says only what is about it. */
@Composable
private fun rejectedText(code: Int): String = when (code) {
    HTTP_NOT_FOUND -> stringResource(Res.string.prometheus_problem_rejected_path)
    HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> stringResource(Res.string.prometheus_problem_rejected_auth, code.toString())
    else -> stringResource(Res.string.prometheus_problem_rejected, code.toString())
}

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404

/** The chart of one measure over the hour that ends at [readAt], when Prometheus was asked. */
@Composable
private fun Chart(chart: PrometheusChart, readAt: Instant) {
    val name = when (chart.measure) {
        PrometheusMeasure.CPU -> stringResource(Res.string.usage_cpu)
        PrometheusMeasure.MEMORY -> stringResource(Res.string.usage_memory)
        PrometheusMeasure.RESTARTS -> stringResource(Res.string.prometheus_restarts)
    }
    Column(Modifier.fillMaxWidth().testTag(chartTag(chart.measure)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        when (val state = chart.state) {
            is ChartState.Values -> {
                val values = state.points.map { it.value }
                val format = { value: Long -> chartValue(chart.measure, value) }
                val spoken = @Composable { value: Long -> spokenChartValue(chart.measure, value) }
                val latest = values.lastOrNull()
                Text(
                    if (latest != null) "$name ${format(latest)}" else name,
                    Modifier.spokenAs(latest?.let { "$name ${spoken(it)}" }),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Pock8sTheme.colors.text,
                )
                if (values.size > 1) {
                    Muted(
                        stringResource(Res.string.prometheus_range, format(values.min()), format(values.max())),
                        Modifier.spokenAs(stringResource(Res.string.prometheus_range, spoken(values.min()), spoken(values.max()))),
                    )
                    val description = stringResource(
                        Res.string.prometheus_chart,
                        name,
                        values.size.toString(),
                        spoken(values.min()),
                        spoken(values.max()),
                        spoken(values.last()),
                    )
                    Sparkline(lineOverTime(state.points, readAt), description, Modifier.fillMaxWidth().height(CHART_HEIGHT))
                }
                if (state.skipped > 0) Muted(pluralStringResource(Res.plurals.prometheus_skipped, state.skipped, state.skipped))
            }
            ChartState.Empty -> {
                Text(name, style = MaterialTheme.typography.bodyLarge, color = Pock8sTheme.colors.text)
                Muted(
                    stringResource(
                        if (chart.measure ==
                            PrometheusMeasure.RESTARTS
                        ) {
                            Res.string.prometheus_empty_restarts
                        } else {
                            Res.string.prometheus_empty
                        },
                    ),
                )
            }
            is ChartState.QueryError -> {
                Text(name, style = MaterialTheme.typography.bodyLarge, color = Pock8sTheme.colors.text)
                val type = state.errorType
                val code = state.code
                Muted(
                    when {
                        type != null -> stringResource(Res.string.prometheus_query_error_type, type)
                        code != null -> stringResource(Res.string.prometheus_query_error_code, code.toString())
                        else -> stringResource(Res.string.prometheus_query_error)
                    },
                )
            }
            is ChartState.Unreadable -> {
                Text(name, style = MaterialTheme.typography.bodyLarge, color = Pock8sTheme.colors.text)
                Muted(stringResource(Res.string.prometheus_unreadable))
            }
        }
    }
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
}

private val CHART_HEIGHT = 48.dp

const val PROMETHEUS_TAG: String = "prometheus"
const val PROMETHEUS_WARNING_TAG: String = "prometheus-warning"
const val PROMETHEUS_SETTINGS_TAG: String = "prometheus-settings"
const val PROMETHEUS_DISMISS_TAG: String = "prometheus-dismiss"

fun chartTag(measure: PrometheusMeasure): String = "prometheus-chart-${measure.name.lowercase()}"
