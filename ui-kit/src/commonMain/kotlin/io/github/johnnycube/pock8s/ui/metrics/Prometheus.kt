package io.github.johnnycube.pock8s.ui.metrics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusChart
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.prometheus_chart
import io.github.johnnycube.pock8s.ui.resources.prometheus_choose
import io.github.johnnycube.pock8s.ui.resources.prometheus_choose_one
import io.github.johnnycube.pock8s.ui.resources.prometheus_empty
import io.github.johnnycube.pock8s.ui.resources.prometheus_empty_restarts
import io.github.johnnycube.pock8s.ui.resources.prometheus_failed
import io.github.johnnycube.pock8s.ui.resources.prometheus_forbidden
import io.github.johnnycube.pock8s.ui.resources.prometheus_loading
import io.github.johnnycube.pock8s.ui.resources.prometheus_not_found
import io.github.johnnycube.pock8s.ui.resources.prometheus_off
import io.github.johnnycube.pock8s.ui.resources.prometheus_open_settings
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_no_endpoints
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_port_not_found
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_service_not_found
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_timeout
import io.github.johnnycube.pock8s.ui.resources.prometheus_problem_unreachable
import io.github.johnnycube.pock8s.ui.resources.prometheus_query_error
import io.github.johnnycube.pock8s.ui.resources.prometheus_query_error_code
import io.github.johnnycube.pock8s.ui.resources.prometheus_query_error_type
import io.github.johnnycube.pock8s.ui.resources.prometheus_range
import io.github.johnnycube.pock8s.ui.resources.prometheus_restarts
import io.github.johnnycube.pock8s.ui.resources.prometheus_skipped
import io.github.johnnycube.pock8s.ui.resources.prometheus_source
import io.github.johnnycube.pock8s.ui.resources.prometheus_unreachable_title
import io.github.johnnycube.pock8s.ui.resources.prometheus_unreadable
import io.github.johnnycube.pock8s.ui.resources.usage_cpu
import io.github.johnnycube.pock8s.ui.resources.usage_memory
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Where a screen gets the Prometheus charts from (M7-4): `ObservePrometheus` and `ChoosePrometheusSource` in the app,
 * scripted in tests. The screen collects [observe] only while it is on display.
 */
interface PrometheusFeed {
    fun observe(cluster: ClusterId, target: UsageTarget): Flow<PrometheusState>

    /** Stores the Service the user picked among the detection's candidates. */
    suspend fun choose(cluster: ClusterId, source: PrometheusSource): Outcome<Unit>
}

/**
 * The Prometheus charts of one object (M7-4), or why there are none: off (with the way to the cluster's settings), no
 * Prometheus found (with the labels looked for), the Services found to choose from (one too: none is read before the user
 * chose it), the permission it needs, a Prometheus the proxy
 * cannot reach, or a failure. Each chart says its own state: values with the latest, lowest and highest as text, no data,
 * or a query Prometheus refused. Every value is text; the line has a content description and nothing depends on colour.
 * The Service's name is the cluster's text, shown whole.
 */
@Composable
fun PrometheusSection(
    state: PrometheusState,
    onChoose: (PrometheusSource) -> Unit,
    onOpenSettings: () -> Unit,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().testTag(PROMETHEUS_TAG), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (state) {
            PrometheusState.Loading -> Muted(stringResource(Res.string.prometheus_loading))
            PrometheusState.Off -> {
                Muted(stringResource(Res.string.prometheus_off))
                TextAction(onClick = onOpenSettings, modifier = Modifier.testTag(PROMETHEUS_SETTINGS_TAG)) {
                    Text(stringResource(Res.string.prometheus_open_settings))
                }
            }
            PrometheusState.NotFound -> {
                Text(stringResource(Res.string.prometheus_not_found), style = MaterialTheme.typography.bodyMedium)
                PrometheusLimits.SELECTORS.forEach { Text(it, style = Pock8sTheme.type.monoSmall) }
            }
            is PrometheusState.Choose -> {
                val ask = if (state.candidates.size == 1) Res.string.prometheus_choose_one else Res.string.prometheus_choose
                Text(stringResource(ask), style = MaterialTheme.typography.bodyMedium)
                state.candidates.forEach { candidate ->
                    OutlinedButton(
                        onClick = { onChoose(candidate) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = Dimensions.MinTouchTarget).testTag(chooseTag(candidate)),
                        // A name over several lines in a pill loses its first and last letters to the rounding.
                        shape = MaterialTheme.shapes.small,
                    ) { WholeUntrustedText(candidate.label, style = Pock8sTheme.type.mono) }
                }
            }
            is PrometheusState.Forbidden -> {
                WholeUntrustedText(stringResource(Res.string.prometheus_forbidden, state.failure.missingPermission()))
                state.failure.kubectl()?.let { command ->
                    CommandText(command)
                    TextAction(onClick = { onCopy(command) }) { CopyCheckLabel() }
                }
            }
            is PrometheusState.Unreachable -> {
                Text(
                    stringResource(Res.string.prometheus_unreachable_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = Pock8sTheme.colors.text,
                )
                WholeUntrustedText(state.source.label, style = Pock8sTheme.type.monoSmall, color = Pock8sTheme.colors.textMuted)
                Text(stringResource(problemText(state.problem)), style = MaterialTheme.typography.bodyMedium)
                if (state.problem == ProxyProblem.SERVICE_NOT_FOUND || state.problem == ProxyProblem.PORT_NOT_FOUND) {
                    TextAction(onClick = onOpenSettings) { Text(stringResource(Res.string.prometheus_open_settings)) }
                }
            }
            is PrometheusState.Failed -> UntrustedText(
                stringResource(Res.string.prometheus_failed, failureText(state.failure)),
                allowLineBreaks = true,
                maxLines = Int.MAX_VALUE,
            )
            is PrometheusState.Ready -> {
                WholeUntrustedText(
                    stringResource(Res.string.prometheus_source, state.source.label),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                )
                state.charts.forEach { Chart(it) }
            }
        }
    }
}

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

@Composable
private fun Chart(chart: PrometheusChart) {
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
                val latest = values.lastOrNull()
                Text(
                    if (latest != null) "$name ${format(latest)}" else name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Pock8sTheme.colors.text,
                )
                if (values.size > 1) {
                    Muted(stringResource(Res.string.prometheus_range, format(values.min()), format(values.max())))
                    val description = stringResource(
                        Res.string.prometheus_chart,
                        name,
                        values.size.toString(),
                        format(values.min()),
                        format(values.max()),
                        format(values.last()),
                    )
                    Sparkline(values, description, Modifier.fillMaxWidth().height(CHART_HEIGHT))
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
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
}

private val CHART_HEIGHT = 48.dp

const val PROMETHEUS_TAG: String = "prometheus"
const val PROMETHEUS_SETTINGS_TAG: String = "prometheus-settings"

fun chartTag(measure: PrometheusMeasure): String = "prometheus-chart-${measure.name.lowercase()}"

fun chooseTag(source: PrometheusSource): String = "prometheus-choose-${source.label}"
