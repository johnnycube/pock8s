package io.github.johnnycube.pock8s.ui.metrics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ChartPoint
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PrometheusChart
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val MI = 1024L * 1024
private val now = Instant.parse("2026-12-23T10:10:00Z")
private val source = PrometheusSource("monitoring", "prometheus-operated", "web")

/** An hour of CPU (millicores) and memory (MiB), a point a minute, made to look like a busy pod. */
private fun points(scale: Long, base: (Int) -> Int) = (0..60).map { ChartPoint(now - (60 - it).minutes, base(it) * scale) }

private val cpu = points(1_000_000) { 120 + (it * 37 % 90) + if (it in 40..46) 160 else 0 }
private val memory = points(MI) { 300 + it / 2 }

/** The charts of a workload: CPU and memory over the hour, restarts as one number. */
val workloadCharts = PrometheusState.Ready(
    source,
    listOf(
        PrometheusChart(PrometheusMeasure.CPU, ChartState.Values(cpu)),
        PrometheusChart(PrometheusMeasure.MEMORY, ChartState.Values(memory, skipped = 2)),
        PrometheusChart(PrometheusMeasure.RESTARTS, ChartState.Values(listOf(ChartPoint(now, 3)))),
    ),
    now,
)

private val denied = KubeFailure.Forbidden(
    AccessQuery("get", "", "services", "proxy", name = "prometheus-operated:web"),
    "monitoring",
    AccessSubject("ada@example.com", listOf("platform", "system:authenticated")),
)

/** Every state of the Prometheus section (M7-4), as the detail shows it. */
@OptIn(ExperimentalTestApi::class)
class PrometheusSectionTest {
    @Composable
    private fun Charts() {
        Column(Modifier.padding(16.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PrometheusSection(workloadCharts, {}, {}, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            PrometheusSection(
                PrometheusState.Ready(
                    source,
                    listOf(
                        PrometheusChart(PrometheusMeasure.CPU, ChartState.QueryError(errorType = "bad_data")),
                        PrometheusChart(PrometheusMeasure.MEMORY, ChartState.Unreadable(PrometheusRefusal.TOO_MANY)),
                        PrometheusChart(PrometheusMeasure.RESTARTS, ChartState.Empty),
                    ),
                    now,
                ),
                {},
                {},
                {},
            )
        }
    }

    @Composable
    private fun Problems() {
        Column(Modifier.padding(16.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PrometheusSection(PrometheusState.Off, {}, {}, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            PrometheusSection(PrometheusState.NotFound, {}, {}, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            PrometheusSection(
                PrometheusState.Choose(listOf(PrometheusSource("monitoring", "kube-prometheus-stack-prometheus", "http-web"))),
                {},
                {},
                {},
            )
            HorizontalDivider(color = Pock8sTheme.colors.line)
            PrometheusSection(PrometheusState.Forbidden(denied), {}, {}, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            PrometheusSection(PrometheusState.Unreachable(source, ProxyProblem.NO_ENDPOINTS), {}, {}, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            PrometheusSection(PrometheusState.Failed(KubeFailure.Unreachable()), {}, {}, {})
        }
    }

    @Test
    fun charts() = ScreenshotMatrix.capture("prometheus-charts", height = 900) { Charts() }

    @Test
    fun problems() = ScreenshotMatrix.capture("prometheus-problems", height = 1300) { Problems() }

    @Test
    fun chartsLargeFont() = ScreenshotMatrix.captureLargeFont("prometheus-charts", height = 2300) { Charts() }

    @Test
    fun problemsLargeFont() = ScreenshotMatrix.captureLargeFont("prometheus-problems", height = 3200) { Problems() }

    @Test
    fun everyChartSaysInWordsWhatItDraws() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            PrometheusSection(workloadCharts, {}, {}, {})
        }) {
            val descriptions = onAllNodesWithTag(SPARKLINE_TAG).fetchSemanticsNodes()
                .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() }
            assertEquals(
                listOf(
                    "CPU over the last hour, 61 points: lowest 120m, highest 362m, now 180m",
                    "Memory over the last hour, 61 points: lowest 300Mi, highest 330Mi, now 330Mi",
                ),
                descriptions,
            )
            onNodeWithText("Restarts in the last hour 3").assertExists()
            onNodeWithText("2 values Prometheus sent are not numbers and are left out.").assertExists()
            onNodeWithText("From monitoring/prometheus-operated:web, the last hour, a point a minute").assertExists()
        }
    }

    @Test
    fun aServiceIsChosenOnlyByItsButtonAndOffLeadsToTheSettings() {
        val chosen = mutableListOf<PrometheusSource>()
        var settings = 0
        val other = PrometheusSource("monitoring", "kube-prometheus-stack-prometheus", "http-web")
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            PrometheusSection(PrometheusState.Choose(listOf(source, other)), { chosen += it }, { settings++ }, {})
        }) {
            onNodeWithTag(chooseTag(other)).performClick()
        }
        assertEquals(listOf(other), chosen)
        // The only Service found is not read either until it is tapped.
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            PrometheusSection(PrometheusState.Choose(listOf(source)), { chosen += it }, { settings++ }, {})
        }) {
            onNodeWithText("One Service carries a Prometheus label", substring = true).assertExists()
            onNodeWithText("so choose only a Prometheus you trust", substring = true).assertExists()
            onNodeWithTag(chooseTag(source)).performClick()
        }
        assertEquals(listOf(other, source), chosen)
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            PrometheusSection(PrometheusState.Off, {}, { settings++ }, {})
        }) {
            onNodeWithTag(PROMETHEUS_SETTINGS_TAG).performClick()
        }
        assertEquals(1, settings)
    }

    @Test
    fun aDenialNamesTheProxyPermissionAndOffersTheCheck() {
        var copied: String? = null
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            PrometheusSection(PrometheusState.Forbidden(denied), {}, {}, { copied = it })
        }) {
            onNodeWithText("services/proxy", substring = true).assertExists()
            onNodeWithText("Copy check for", substring = true).performClick()
        }
        assertEquals(
            true,
            copied?.startsWith("kubectl auth can-i get services/prometheus-operated:web --subresource=proxy -n monitoring"),
            copied,
        )
    }
}
