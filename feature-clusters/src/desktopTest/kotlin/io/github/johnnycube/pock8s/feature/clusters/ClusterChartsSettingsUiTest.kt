package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpointField
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.settings.ChartsState
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsIntent
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.SettingsTags
import io.github.johnnycube.pock8s.navigation.ClusterSettingsSection
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

/** The section on the Prometheus charts in a cluster's settings: its words, its choices and its fields. */
@OptIn(ExperimentalTestApi::class)
class ClusterChartsSettingsUiTest {
    private val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)
    private val modes = listOf(PrometheusMode.AUTOMATIC, PrometheusMode.CUSTOM, PrometheusMode.OFF)

    private fun shows(
        charts: ChartsState,
        height: Int = 3200,
        section: ClusterSettingsSection? = null,
        intents: MutableList<ClusterSettingsIntent> = mutableListOf(),
        block: DesktopComposeUiTest.() -> Unit,
    ) {
        val state = ClustersSamples.settings(charts = charts)
        ScreenshotMatrix.render(
            compact,
            height = height,
            content = { ClusterSettingsScreen(state, onIntent = { intents += it }, section = section) },
            block = block,
        )
    }

    private fun DesktopComposeUiTest.says(vararg texts: String) = texts.forEach { onNodeWithText(it, substring = true).assertExists(it) }

    @Test
    fun `each choice is a radio button that says whether it is chosen`() {
        val intents = mutableListOf<ClusterSettingsIntent>()
        shows(ChartsState(), intents = intents) {
            for (mode in modes) {
                onNodeWithTag(SettingsTags.charts(mode))
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                    .assertHeightIsAtLeast(48.dp)
            }
            onNodeWithTag(SettingsTags.charts(PrometheusMode.AUTOMATIC)).assertIsSelected()
            onNodeWithTag(SettingsTags.charts(PrometheusMode.OFF)).assertIsNotSelected().performClick()
            says("Not looked yet. pock8s looks when you open a node, a pod or a workload.", "Look again")
            onNodeWithTag(SettingsTags.CHARTS_WARN).assertDoesNotExist()
        }
        assertEquals<List<ClusterSettingsIntent>>(listOf(ClusterSettingsIntent.SetChartsMode(PrometheusMode.OFF)), intents)
    }

    @Test
    fun `the status says what was found and by which mark`() {
        shows(ClustersSamples.chartsFound) {
            says("monitoring/kube-prometheus-stack-prometheus:http-web", "By the label app=kube-prometheus-stack-prometheus.")
        }
        val operator = PrometheusDetection.Found(
            PrometheusEndpoint("monitoring", "prometheus-operated", "web"),
            FoundBy.PROMETHEUS_OPERATOR,
        )
        shows(ChartsState(detection = DetectionStatus.Done(operator))) {
            says("The operator’s shared Service. Choose Custom if this namespace has several Prometheus.")
        }
        shows(ChartsState(detection = DetectionStatus.Done(PrometheusDetection.Unknown(KubeFailure.Timeout)))) {
            says("The cluster could not be asked.")
        }
        shows(ChartsState(detection = DetectionStatus.Looking)) {
            says("Looking for Prometheus")
            onNodeWithTag(SettingsTags.CHARTS_LOOK).assertIsNotEnabled()
        }
    }

    @Test
    fun `off shows no status and no button`() {
        shows(ChartsState(PrometheusSetting(PrometheusMode.OFF))) {
            onNodeWithTag(SettingsTags.charts(PrometheusMode.OFF)).assertIsSelected()
            onNodeWithTag(SettingsTags.CHARTS_STATUS).assertDoesNotExist()
            onNodeWithTag(SettingsTags.CHARTS_LOOK).assertDoesNotExist()
        }
    }

    @Test
    fun `settings that cannot be read are said and only a readable document takes a choice`() {
        val unreadable = PrometheusSetting(PrometheusMode.UNREADABLE)
        shows(ChartsState(unreadable)) {
            says("This version of pock8s cannot read the saved choice")
            modes.forEach { onNodeWithTag(SettingsTags.charts(it)).assertIsNotSelected() }
        }
        shows(ChartsState(unreadable, damaged = true)) {
            says("The saved settings of this cluster cannot be read")
            modes.forEach { onNodeWithTag(SettingsTags.charts(it)).assertIsNotEnabled() }
        }
    }

    @Test
    fun `a warning put away comes back with its switch`() {
        val missing = DetectionStatus.Done(PrometheusDetection.NotInstalled)
        val intents = mutableListOf<ClusterSettingsIntent>()
        shows(ChartsState(PrometheusSetting(dismissed = PrometheusWarning.NOT_INSTALLED), detection = missing), intents = intents) {
            says("No charts: no Prometheus found")
            onNodeWithTag(SettingsTags.CHARTS_WARN).performScrollTo().assertIsOff().performClick()
        }
        shows(ChartsState(PrometheusSetting(dismissed = PrometheusWarning.SEVERAL), detection = missing)) {
            onNodeWithTag(SettingsTags.CHARTS_WARN).assertIsOn()
        }
        assertEquals<List<ClusterSettingsIntent>>(listOf(ClusterSettingsIntent.SetChartsWarning(true)), intents)
    }

    @Test
    fun `each of several has its own button`() {
        val intents = mutableListOf<ClusterSettingsIntent>()
        val second = PrometheusEndpoint("team-a", "prometheus", "web")
        shows(ClustersSamples.chartsSeveral, intents = intents) {
            says("No charts: several Prometheus Services found", "monitoring/prometheus:web", "team-a/prometheus:web")
            onNodeWithTag(SettingsTags.useCandidate(second)).performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals<List<ClusterSettingsIntent>>(listOf(ClusterSettingsIntent.UseCandidate(second)), intents)
    }

    @Test
    fun `each field says what is wrong with it`() {
        shows(ClustersSamples.chartsCustom.copy(endpointErrors = PrometheusEndpointField.entries.toSet())) {
            says(
                "Check again",
                "The Service has no such port.",
                "A namespace is lowercase letters, digits and -.",
                "A Service’s name is lowercase letters, digits and -, and starts with a letter.",
                "A port is a number from 1 to 65535 or a port name.",
                "A path prefix starts with / and has no .., ? or #.",
            )
        }
    }

    @Test
    fun `opened for the charts the page scrolls to them and a screen reader starts at their heading`() {
        shows(ClustersSamples.chartsFound, height = 640) {
            onNodeWithText("Prometheus charts").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        }
        shows(ClustersSamples.chartsFound, height = 640, section = ClusterSettingsSection.METRICS) {
            onNodeWithTag(SettingsTags.charts(PrometheusMode.AUTOMATIC)).assertIsDisplayed()
            onNodeWithText("Prometheus charts").assertIsDisplayed().assertIsFocused()
        }
    }

    @Test
    fun `the page goes to the charts once and the heading is no stop of the keyboard afterwards`() {
        opened { recreate ->
            waitForIdle()
            onNodeWithText("Prometheus charts").assertIsFocused()
            onRoot().performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("Prometheus charts").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
            onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
            onNodeWithText("Prometheus charts").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
            recreate()
            waitForIdle()
            onNodeWithText("Prometheus charts").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        }
    }

    /** A rotation while the page still scrolls ends the effect before the heading has the focus: the new page takes it. */
    @Test
    fun `opened for the charts and recreated on the way there the page still goes to them`() {
        opened(paused = true) { recreate ->
            repeat(3) { mainClock.advanceTimeByFrame() }
            assertEquals(0, onAllNodes(isFocused()).fetchSemanticsNodes().size, "not there yet")
            recreate()
            mainClock.autoAdvance = true
            waitForIdle()
            onNodeWithText("Prometheus charts").assertIsDisplayed().assertIsFocused()
        }
    }

    /** The page opened for the charts in a small window, saved and composed anew by `recreate`, also between two frames. */
    private fun opened(paused: Boolean = false, block: DesktopComposeUiTest.(recreate: () -> Unit) -> Unit) {
        runDesktopComposeUiTest(width = 400, height = 640, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            mainClock.autoAdvance = !paused
            var shown by mutableStateOf(true)
            setContent {
                val holder = rememberSaveableStateHolder()
                Themed(compact) {
                    if (shown) {
                        holder.SaveableStateProvider("page") {
                            val state = ClustersSamples.settings(charts = ClustersSamples.chartsFound)
                            ClusterSettingsScreen(state, onIntent = {}, section = ClusterSettingsSection.METRICS)
                        }
                    }
                }
            }
            block {
                for (next in listOf(false, true)) {
                    shown = next
                    repeat(2) { mainClock.advanceTimeByFrame() }
                }
            }
        }
    }

    /** The four fields hold names of the cluster, and what is half typed outlives a rotation. */
    @Test
    fun `the fields are private and what is typed survives recreation`() {
        val lab = Fixtures.cluster()
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(lab)
        harness.clusterSettings.setPrometheus(lab.id, PrometheusSetting(PrometheusMode.CUSTOM))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.settings(scope, lab.id)
        val privacy = MarkingKeyboardPrivacy()
        try {
            typing({ privacy.Provide { LiveSettings(viewModel) } }) { recreate ->
                for (field in PrometheusEndpointField.entries) {
                    onNode(
                        hasTestTag(SettingsTags.endpoint(field)) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.KEYS_ONLY_TAG)),
                    ).assertExists("$field")
                }
                onNodeWithTag(SettingsTags.endpoint(PrometheusEndpointField.SERVICE)).performScrollTo().performTextInput("Prometheus x")
                recreate()
                onNodeWithTag(SettingsTags.endpoint(PrometheusEndpointField.SERVICE)).assertTextContains("prometheusx")
            }
        } finally {
            scope.cancel()
        }
    }

    private fun typing(content: @Composable () -> Unit, block: DesktopComposeUiTest.(recreate: () -> Unit) -> Unit) {
        runDesktopComposeUiTest(width = 400, height = 3200, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            val recreation = RecreationTester(this)
            recreation.setContent { Themed(compact) { content() } }
            block { recreation.recreate() }
        }
    }
}
