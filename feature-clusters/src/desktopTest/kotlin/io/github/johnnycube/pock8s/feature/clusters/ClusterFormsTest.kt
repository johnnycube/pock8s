package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpointField
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.add.AddTags
import io.github.johnnycube.pock8s.feature.clusters.add.ChoiceError
import io.github.johnnycube.pock8s.feature.clusters.add.MAX_SECRET
import io.github.johnnycube.pock8s.feature.clusters.add.ManualAuth
import io.github.johnnycube.pock8s.feature.clusters.add.ManualField
import io.github.johnnycube.pock8s.feature.clusters.add.ManualTls
import io.github.johnnycube.pock8s.feature.clusters.add.SecretField
import io.github.johnnycube.pock8s.feature.clusters.add.SourceKind
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterTags
import io.github.johnnycube.pock8s.feature.clusters.credential.CredentialTags
import io.github.johnnycube.pock8s.feature.clusters.settings.ChartsState
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.SettingsTags
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What the forms of a cluster say, and that what they say is in view: a phone's keyboard leaves half of the screen. */
class ClusterFormsTest {
    private fun live(
        height: Int,
        size: ScreenshotSize = ScreenshotSize.COMPACT,
        content: @Composable (CoroutineScope) -> Unit,
        block: DesktopComposeUiTest.() -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), height = height, content = {
                content(scope)
            }, block = block)
        } finally {
            scope.cancel()
        }
    }

    private fun byHand(height: Int, block: DesktopComposeUiTest.(((AddClusterIntent) -> Unit)) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = ClustersHarness().add(scope)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
        try {
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), height = height, content = {
                LiveAdd(viewModel)
            }) { block(viewModel::onIntent) }
        } finally {
            scope.cancel()
        }
    }

    private fun DesktopComposeUiTest.isRadio(tag: String) =
        onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))

    @Test
    fun `only one can be chosen, so each choice of the form is a radio button of a group`() = byHand(height = 3000) { _ ->
        isRadio(ClusterTags.environment(Environment.LAB)).assertIsSelected()
        isRadio(ClusterTags.environment(Environment.PRODUCTION)).assertIsNotSelected()
        isRadio("add-tls-verified").assertIsSelected()
        isRadio("add-auth-token").assertIsSelected()
        isRadio("add-auth-oidc").assertIsNotSelected()
        for (tag in listOf(ClusterTags.environment(Environment.LAB), "add-tls-verified", "add-auth-token")) {
            val parent = onNodeWithTag(tag).fetchSemanticsNode().parent
            assertNotNull(parent?.config?.getOrNull(SemanticsProperties.SelectableGroup), tag)
        }
    }

    /** A rename said "Something went wrong. Nothing was changed.", and at no field. */
    @Test
    fun `a rename to the name and the code of the demo is refused at their fields`() {
        val violations = setOf(ClusterViolation.NAME_OF_THE_DEMO, ClusterViolation.CODE_OF_THE_DEMO)
        val state = ClustersSamples.settings().copy(nameErrors = violations)
        live(height = 2000, content = { ClusterSettingsScreen(state, onIntent = {}) }) {
            onNodeWithText("This name belongs to the demo cluster.", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("This code belongs to the demo cluster.", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    /** Said at the fields of both forms, and not only by the import that refuses them. */
    @Test
    fun `the name and the code of the demo are refused at their fields`() {
        byHand(height = 3000) { onIntent ->
            onIntent(AddClusterIntent.EditManual(ManualField.NAME, "demo"))
            onIntent(AddClusterIntent.EditManual(ManualField.CODE, "DEMO"))
            onIntent(AddClusterIntent.SubmitManual)
            waitForIdle()
            onNodeWithText("This name belongs to the demo cluster.", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("This code belongs to the demo cluster.", useUnmergedTree = true).assertIsDisplayed()
        }
        val state = ClustersSamples.addReviewOf(Fixtures.tokenContext("lab"))
        val rows = state.review!!.rows.map {
            it.copy(errors = setOf(ChoiceError.DEMO_NAME, ChoiceError.DEMO_CODE, ChoiceError.DUPLICATE_NAME))
        }
        live(height = 2000, content = { AddClusterScreen(state.copy(review = state.review!!.copy(rows = rows)), onIntent = {}) }) {
            onNodeWithText("This name belongs to the demo cluster.", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("This code belongs to the demo cluster.", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun `a token that is too long says so in view and out loud`() = byHand(height = 420) { _ ->
        onNodeWithTag(AddTags.secret(SecretField.TOKEN)).performScrollTo().performTextInput("t".repeat(MAX_SECRET + 1))
        waitForIdle()
        onNodeWithText(TOO_LONG, useUnmergedTree = true).assertWhole(420)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun `the credential's token that is too long says so in view`() {
        val lab = Fixtures.cluster()
        val harness = ClustersHarness(root = Route.Clusters).also { it.seed(lab) }
        live(height = 420, content = { scope ->
            val viewModel = remember { harness.credential(scope, lab.id) }
            LiveCredential(viewModel)
        }) {
            onNodeWithTag(CredentialTags.TOKEN).performScrollTo().performTextInput("t".repeat(MAX_SECRET + 1))
            waitForIdle()
            onNodeWithText(TOO_LONG, useUnmergedTree = true).assertWhole(420)
        }
    }

    @Test
    fun `a certificate that is too long is not cut but refused with a word`() = byHand(height = 3000) { onIntent ->
        val long = "-----BEGIN CERTIFICATE-----\n" + "A".repeat(MAX_SECRET)
        onNodeWithTag(AddTags.manual(ManualField.CA_PEM)).performTextInput(long)
        waitForIdle()
        onNodeWithTag(AddTags.manual(ManualField.CA_PEM)).assert(hasText(TOO_LONG)).assert(hasNoTypedText())
        onIntent(AddClusterIntent.ManualTlsChoice(ManualTls.VERIFIED))
        onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.CLIENT_CERTIFICATE))
        waitForIdle()
        onNodeWithTag(AddTags.manual(ManualField.CERTIFICATE_PEM)).performTextInput(long)
        waitForIdle()
        onNodeWithTag(AddTags.manual(ManualField.CERTIFICATE_PEM)).assert(hasText(TOO_LONG)).assert(hasNoTypedText())
    }

    private fun hasNoTypedText() =
        SemanticsMatcher("is empty") { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "" }

    @Test
    fun `custom without a Service says that none is entered and offers no check`() = custom(endpoint = null, height = 3600) {
        onNodeWithText("No Service is entered yet", substring = true).assertExists()
        onNodeWithTag(SettingsTags.CHARTS_LOOK).assertDoesNotExist()
        onNodeWithText("Not checked yet", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the answer to Save and check comes into view with nothing over it`() = custom(endpoint = null, height = 640) {
        val values = mapOf(
            PrometheusEndpointField.NAMESPACE to "monitoring",
            PrometheusEndpointField.SERVICE to "prometheus",
            PrometheusEndpointField.PORT to "web",
        )
        for ((field, text) in values) onNodeWithTag(SettingsTags.endpoint(field)).performScrollTo().performTextInput(text)
        onNodeWithTag(SettingsTags.CHARTS_SAVE).performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("It answers as Prometheus does.").assertWhole(640)
        onNodeWithTag(ClusterTags.NOTICE).assertDoesNotExist()
    }

    @Test
    fun `the answer to a changed endpoint comes into view over the one before`() =
        custom(endpoint = PrometheusEndpoint("monitoring", "prometheus", "web"), height = 420) {
            onNodeWithTag(SettingsTags.CHARTS_LOOK).performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("It answers as Prometheus does.").assertExists()
            onNodeWithTag(SettingsTags.endpoint(PrometheusEndpointField.PATH_PREFIX)).performScrollTo().performTextInput("/prometheus")
            onNodeWithTag(SettingsTags.CHARTS_SAVE).performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("It answers as Prometheus does.").assertWhole(420)
        }

    /** The model may take a frame to say that it is busy; until then the answer before still stands there. */
    @Test
    fun `an answer that comes late still comes into view`() {
        val endpoint = PrometheusEndpoint("monitoring", "prometheus", "web")
        val before = DetectionStatus.Done(PrometheusDetection.Found(endpoint, FoundBy.CUSTOM))
        fun charts(detection: DetectionStatus) =
            ChartsState(
                PrometheusSetting(PrometheusMode.CUSTOM, endpoint),
                detection = detection,
                endpointDraft = endpoint.copy(port = "9090"),
            )
        for (late in listOf(before, DetectionStatus.Done(PrometheusDetection.Found(endpoint.copy(port = "9090"), FoundBy.CUSTOM)))) {
            var charts by mutableStateOf(charts(before))
            live(height = 420, content = {
                ClusterSettingsScreen(remember { ClustersSamples.settings() }.copy(charts = charts), onIntent = {})
            }) {
                onNodeWithTag(SettingsTags.CHARTS_SAVE).performScrollTo().performClick()
                waitForIdle()
                charts = charts(DetectionStatus.Looking)
                waitForIdle()
                onNodeWithTag(SettingsTags.CHARTS_SAVE).performScrollTo()
                charts = charts(late)
                waitForIdle()
                onNodeWithText("It answers as Prometheus does.").assertWhole(420)
                // Said once: what changes later leaves the page where the user has it.
                onNodeWithTag(SettingsTags.NAME).performScrollTo()
                charts = charts(DetectionStatus.Done(PrometheusDetection.Unknown(KubeFailure.Server(500, "no"))))
                waitForIdle()
                onNodeWithTag(SettingsTags.NAME).assertWhole(420)
            }
        }
    }

    @Test
    fun `a refused endpoint leaves its error in view`() =
        custom(endpoint = PrometheusEndpoint("monitoring", "prometheus", "web"), height = 420) {
            onNodeWithTag(SettingsTags.CHARTS_LOOK).performScrollTo().performClick()
            waitForIdle()
            onNodeWithTag(SettingsTags.endpoint(PrometheusEndpointField.PATH_PREFIX)).performScrollTo().performTextInput("a b?")
            onNodeWithTag(SettingsTags.CHARTS_SAVE).performScrollTo()
            onNodeWithTag(SettingsTags.CHARTS_SAVE).performClick()
            waitForIdle()
            onNodeWithTag(SettingsTags.endpoint(PrometheusEndpointField.PATH_PREFIX)).assertIsDisplayed()
            onNodeWithText("It answers as Prometheus does.").assertIsNotDisplayed()
        }

    private fun custom(endpoint: PrometheusEndpoint?, height: Int, block: DesktopComposeUiTest.() -> Unit) {
        val lab = Fixtures.cluster()
        val harness = ClustersHarness(root = Route.Clusters).also { it.seed(lab) }
        harness.clusterSettings.setPrometheus(lab.id, PrometheusSetting(PrometheusMode.CUSTOM, endpoint))
        live(height, content = { scope ->
            val viewModel = remember { harness.settings(scope, lab.id) }
            LiveSettings(viewModel)
        }, block = block)
    }

    @Test
    fun `each of several names its Service on its own button`() =
        live(height = 3600, content = {
            ClusterSettingsScreen(ClustersSamples.settings(charts = ClustersSamples.chartsSeveral), onIntent = {})
        }) {
            val second = PrometheusEndpoint("team-a", "prometheus", "web")
            onNodeWithTag(SettingsTags.useCandidate(second)).assert(hasContentDescription("Use this: team-a/prometheus:web"))
        }

    @Test
    fun `removing the cluster is the last thing on the page`() = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED).forEach { size ->
        live(height = 3600, size = size, content = {
            ClusterSettingsScreen(ClustersSamples.settings(charts = ClustersSamples.chartsSeveral), onIntent = {})
        }) {
            val remove = onNodeWithTag(SettingsTags.REMOVE).getUnclippedBoundsInRoot()
            val charts = onNodeWithTag(SettingsTags.CHARTS).getUnclippedBoundsInRoot()
            assertTrue(remove.top > charts.bottom, "$size: remove at ${remove.top}, the charts end at ${charts.bottom}")
        }
    }

    /** A screen reader puts a pause between the texts of a card; a full stop of the text's own made it two. */
    @Test
    fun `a source card does not end in two full stops`() =
        live(height = 1400, content = { scope -> LiveAdd(remember { ClustersHarness().add(scope) }) }) {
            for (kind in SourceKind.entries) {
                val spoken = onNodeWithTag(AddTags.source(kind)).fetchSemanticsNode().config
                    .getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                assertEquals(1, spoken.size, "$kind")
                assertTrue(!spoken.single().endsWith("."), "$kind: $spoken")
            }
        }

    private fun SemanticsNodeInteraction.assertWhole(height: Int) = apply {
        assertIsDisplayed()
        val bounds = getUnclippedBoundsInRoot()
        assertTrue(bounds.top.value >= 0 && bounds.bottom.value <= height, "$bounds in $height")
    }

    private companion object {
        const val TOO_LONG = "Longer than 64 KB, so nothing of it was kept."
    }
}
