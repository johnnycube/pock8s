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
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ChartPoint
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NoAnswerReason
import io.github.johnnycube.pock8s.domain.model.PrometheusChart
import io.github.johnnycube.pock8s.domain.model.PrometheusDenial
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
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
private val endpoint = PrometheusEndpoint("monitoring", "prometheus-operated", "web")

/** An hour of CPU (millicores) and memory (MiB), a point a minute, made to look like a busy pod. */
private fun points(scale: Long, base: (Int) -> Int) = (0..60).map { ChartPoint(now - (60 - it).minutes, base(it) * scale) }

private val cpu = points(1_000_000) { 120 + (it * 37 % 90) + if (it in 40..46) 160 else 0 }
private val memory = points(MI) { 300 + it / 2 }

/** The charts of a workload: CPU and memory over the hour, restarts as one number. */
val workloadCharts = PrometheusState.Ready(
    endpoint,
    FoundBy.PROMETHEUS_OPERATOR,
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

/** Every state of the Prometheus section, as the detail shows it. */
@OptIn(ExperimentalTestApi::class)
class PrometheusSectionTest {
    @Composable
    private fun Charts() {
        Column(Modifier.padding(16.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PrometheusSection(workloadCharts, {}, {}, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            PrometheusSection(
                PrometheusState.Ready(
                    endpoint,
                    FoundBy.CUSTOM,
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

    /** A pod that started five minutes ago, and one Prometheus lost for a while: neither line fills what was not measured. */
    @Composable
    private fun Gaps() = Column(Modifier.padding(16.dp).widthIn(max = 640.dp)) {
        val state = PrometheusState.Ready(
            endpoint,
            FoundBy.CUSTOM,
            listOf(
                PrometheusChart(PrometheusMeasure.CPU, ChartState.Values(cpu.takeLast(6))),
                PrometheusChart(PrometheusMeasure.MEMORY, ChartState.Values(memory.take(20) + memory[30] + memory.takeLast(15))),
            ),
            now,
        )
        PrometheusSection(state, {}, {}, {})
    }

    @Test
    fun gaps() = ScreenshotMatrix.capture("prometheus-gaps", height = 330) { Gaps() }

    @Test
    fun gapsLargeFont() = ScreenshotMatrix.captureLargeFont("prometheus-gaps", height = 700) { Gaps() }

    @Test
    fun charts() = ScreenshotMatrix.capture("prometheus-charts", height = 900) { Charts() }

    @Test
    fun chartsLargeFont() = ScreenshotMatrix.captureLargeFont("prometheus-charts", height = 2300) { Charts() }

    @Test
    fun everyChartSaysInWordsWhatItDraws() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            PrometheusSection(workloadCharts, {}, {}, {})
        }) {
            val descriptions = onAllNodesWithTag(SPARKLINE_TAG).fetchSemanticsNodes()
                .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() }
            assertEquals(
                listOf(
                    "CPU over the last hour, 61 points: lowest 120 millicores, highest 362 millicores, now 180 millicores",
                    "Memory over the last hour, 61 points: lowest 300 mebibytes, highest 330 mebibytes, now 330 mebibytes",
                ),
                descriptions,
            )
            onNodeWithText("Restarts in the last hour 3").assertExists()
            onNodeWithText("2 values Prometheus sent are not numbers and are left out.").assertExists()
            onNodeWithText("From monitoring/prometheus-operated:web, found automatically, the last hour, a point a minute").assertExists()
        }
    }

    private fun warning(
        detection: PrometheusDetection,
        dismissible: Boolean = true,
        onOpenSettings: () -> Unit = {},
        onDismiss: (PrometheusWarning) -> Unit = {},
        onCopy: (String) -> Unit = {},
        check: ComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
        PrometheusSection(PrometheusState.Warning(detection, dismissible), onOpenSettings, onDismiss, onCopy)
    }) { check() }

    @Test
    fun everyCauseHasItsOwnWords() {
        val silent = { why: NoAnswerReason -> PrometheusDetection.NoAnswer(endpoint, FoundBy.CUSTOM, why) }
        val proxy = "services/proxy"
        val several = listOf("a", "b").map { PrometheusDetection.Found(endpoint.copy(namespace = it), FoundBy.PROMETHEUS_NAME) }
        val unlisted = PrometheusDenial.ListServices(KubeFailure.Forbidden(AccessQuery("list", "", "services"), null))
        val texts = listOf(
            PrometheusDetection.NotInstalled to listOf("No charts: no Prometheus found", "If yours has another name, enter it."),
            PrometheusDetection.NotSetUp to listOf("No charts: no Service entered", "no Service is saved"),
            PrometheusDetection.Ambiguous(several) to
                listOf("No charts: several Prometheus Services found", "pock8s found 2 and reads none of them until you choose one."),
            PrometheusDetection.Ambiguous(several, more = true) to listOf("pock8s found more than 2 and reads none of them"),
            PrometheusDetection.NotAllowed(unlisted) to
                listOf("No charts: pock8s may not look for Prometheus", "Finding it needs"),
            PrometheusDetection.NotAllowed(PrometheusDenial.Proxy(endpoint, denied)) to
                listOf("No charts: reading Prometheus is not allowed", "Reading monitoring/prometheus-operated:web needs", proxy),
            silent(NoAnswerReason.Proxy(ProxyProblem.NO_ENDPOINTS)) to
                listOf(
                    "No charts: Prometheus does not answer",
                    "monitoring/prometheus-operated:web",
                    "No ready Prometheus stands behind the Service.",
                ),
            silent(NoAnswerReason.Rejected(404)) to listOf("It answered with HTTP 404: nothing is at this path. Check the path prefix."),
            silent(NoAnswerReason.Rejected(403)) to
                listOf("It answered with HTTP 403. This comes from a proxy in front of it, not from your sign-in."),
            silent(NoAnswerReason.Rejected(502)) to listOf("It answered with HTTP 502."),
            silent(NoAnswerReason.NotPrometheus) to listOf("not as Prometheus's query API does"),
        )
        for ((detection, words) in texts) {
            warning(detection) { for (text in words) onNodeWithText(text, substring = true).assertExists(text) }
        }
    }

    @Test
    fun aWarningLeadsToTheSettingsAndCanBePutAwayWhereItMay() {
        var settings = 0
        val dismissed = mutableListOf<PrometheusWarning>()
        warning(PrometheusDetection.NotInstalled, onOpenSettings = { settings++ }, onDismiss = { dismissed += it }) {
            onNodeWithText("Set up").assertHeightIsAtLeast(48.dp).performClick()
            onNodeWithText("Don't show again").assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(1, settings)
        assertEquals(listOf(PrometheusWarning.NOT_INSTALLED), dismissed)
        warning(PrometheusDetection.NotInstalled, dismissible = false) { onNodeWithTag(PROMETHEUS_DISMISS_TAG).assertDoesNotExist() }
    }

    @Test
    fun theChartsLeadToTheSettingsAndHiddenDrawsNothing() {
        var settings = 0
        val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)
        ScreenshotMatrix.render(variant, content = { PrometheusSection(workloadCharts, { settings++ }, {}, {}) }) {
            onNodeWithTag(PROMETHEUS_SETTINGS_TAG).assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(1, settings)
        ScreenshotMatrix.render(variant, content = { PrometheusSection(PrometheusState.Hidden, {}, {}, {}) }) {
            onNodeWithTag(PROMETHEUS_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun aDenialNamesTheProxyPermissionAndOffersTheCheck() {
        var copied: String? = null
        warning(PrometheusDetection.NotAllowed(PrometheusDenial.Proxy(endpoint, denied)), onCopy = { copied = it }) {
            onNodeWithText("Copy check for", substring = true).performClick()
        }
        assertEquals(
            true,
            copied?.startsWith("kubectl auth can-i get services/prometheus-operated:web --subresource=proxy -n monitoring"),
            copied,
        )
    }
}
