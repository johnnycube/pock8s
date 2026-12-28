package io.github.johnnycube.pock8s.feature.clusters

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.SecuritySettingChange
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpointField
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.testing.FakePrometheus
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusDecoder
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObservePrometheus
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListIntent
import io.github.johnnycube.pock8s.feature.clusters.settings.ChartsState
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsIntent
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsViewModel
import io.github.johnnycube.pock8s.feature.clusters.settings.ConfirmationState
import io.github.johnnycube.pock8s.feature.clusters.settings.SettingsNotice
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ClusterSettingsViewModelTest {
    private val lab = Fixtures.cluster()

    private fun settingsTest(
        saved: SavedStateHandle = SavedStateHandle(),
        harness: ClustersHarness = ClustersHarness(root = Route.Clusters),
        block: suspend TestScope.(ClustersHarness, ClusterSettingsViewModel) -> Unit,
    ) = runTest(UnconfinedTestDispatcher()) {
        if (harness.clusters.clusters.value.isEmpty()) harness.clusters.save(lab)
        harness.navigator.drill(Route.ClusterSettings(lab.id))
        val viewModel = harness.settings(backgroundScope, lab.id, saved)
        backgroundScope.launch { viewModel.state.collect {} }
        block(harness, viewModel)
    }

    @Test
    fun `renaming checks the rules and saves`() = settingsTest { harness, viewModel ->
        harness.clusters.save(Fixtures.cluster(id = "b", name = "north", code = "NOR"))
        viewModel.onIntent(ClusterSettingsIntent.EditName("NORTH"))
        viewModel.onIntent(ClusterSettingsIntent.SaveName)
        assertEquals(setOf(ClusterViolation.DUPLICATE_NAME), viewModel.state.value.nameErrors)

        viewModel.onIntent(ClusterSettingsIntent.EditName("demo"))
        viewModel.onIntent(ClusterSettingsIntent.EditCode("DEMO"))
        viewModel.onIntent(ClusterSettingsIntent.SaveName)
        val ofTheDemo = setOf(ClusterViolation.NAME_OF_THE_DEMO, ClusterViolation.CODE_OF_THE_DEMO)
        assertEquals(ofTheDemo, viewModel.state.value.nameErrors, "said at the fields")
        assertNull(viewModel.state.value.notice, "and not in general words")
        assertEquals("homelab", harness.clusters.clusters.value.getValue(lab.id).name)

        viewModel.onIntent(ClusterSettingsIntent.EditName("attic"))
        viewModel.onIntent(ClusterSettingsIntent.EditCode("att"))
        viewModel.onIntent(ClusterSettingsIntent.SaveName)
        val stored = harness.clusters.clusters.value.getValue(lab.id)
        assertEquals("attic", stored.name)
        assertEquals("ATT", stored.profile.code)
        assertEquals(SettingsNotice.Saved, viewModel.state.value.notice)
        assertFalse(viewModel.state.value.nameChanged)
    }

    @Test
    fun `lowering the environment asks for re-authentication`() = runTest(UnconfinedTestDispatcher()) {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.clusters.save(Fixtures.cluster(environment = Environment.PRODUCTION))
        val viewModel = harness.settings(backgroundScope, lab.id)
        backgroundScope.launch { viewModel.state.collect {} }

        harness.prompt.cancel = true
        viewModel.onIntent(ClusterSettingsIntent.SetEnvironment(Environment.LAB))
        assertEquals(SettingsNotice.Cancelled, viewModel.state.value.notice)
        assertEquals(Environment.PRODUCTION, harness.clusters.clusters.value.getValue(lab.id).profile.environment)

        harness.prompt.cancel = false
        viewModel.onIntent(ClusterSettingsIntent.SetEnvironment(Environment.LAB))
        assertEquals(Environment.LAB, harness.clusters.clusters.value.getValue(lab.id).profile.environment)
        assertEquals(2, harness.prompt.asked.size)
    }

    @Test
    fun `exec stops counting as a write only after re-authentication and goes to the security log`() = settingsTest { harness, viewModel ->
        assertTrue(assertNotNull(viewModel.state.value.cluster).execCountsAsWrite)

        harness.prompt.cancel = true
        viewModel.onIntent(ClusterSettingsIntent.SetExecCountsAsWrite(false))
        assertEquals(SettingsNotice.Cancelled, viewModel.state.value.notice)
        assertTrue(harness.clusters.clusters.value.getValue(lab.id).profile.execCountsAsWrite)

        harness.prompt.cancel = false
        viewModel.onIntent(ClusterSettingsIntent.SetExecCountsAsWrite(false))
        assertFalse(harness.clusters.clusters.value.getValue(lab.id).profile.execCountsAsWrite)
        assertFalse(assertNotNull(viewModel.state.value.cluster).execCountsAsWrite)
        assertEquals(SecuritySettingChange.ExecPolicyChange(countsAsWrite = false), harness.audit.entries.last().second)

        val asked = harness.prompt.asked.size
        viewModel.onIntent(ClusterSettingsIntent.SetExecCountsAsWrite(true))
        assertTrue(harness.clusters.clusters.value.getValue(lab.id).profile.execCountsAsWrite)
        assertEquals(asked, harness.prompt.asked.size, "raising protection needs no prompt")
    }

    @Test
    fun `an insecure cluster cannot become production`() = runTest(UnconfinedTestDispatcher()) {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.clusters.save(Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(Fixtures.Now))))
        val viewModel = harness.settings(backgroundScope, lab.id)
        backgroundScope.launch { viewModel.state.collect {} }
        viewModel.onIntent(ClusterSettingsIntent.SetEnvironment(Environment.PRODUCTION))
        assertIs<SettingsNotice.Refused>(viewModel.state.value.notice)
        assertEquals(Environment.LAB, harness.clusters.clusters.value.getValue(lab.id).profile.environment)
    }

    @Test
    fun `removal asks first and then forgets the cluster`() = settingsTest { harness, viewModel ->
        viewModel.onIntent(ClusterSettingsIntent.AskRemove)
        assertTrue(viewModel.state.value.confirmRemove)
        viewModel.onIntent(ClusterSettingsIntent.CancelRemove)
        assertFalse(viewModel.state.value.confirmRemove)
        assertTrue(lab.id in harness.clusters.clusters.value)

        viewModel.onIntent(ClusterSettingsIntent.AskRemove)
        viewModel.onIntent(ClusterSettingsIntent.ConfirmRemove)
        assertFalse(lab.id in harness.clusters.clusters.value)
        assertEquals(Route.Clusters, harness.navigator.stack.value.top)
    }

    @Test
    fun `the typed name and an open confirmation survive a new ViewModel`() {
        val saved = SavedStateHandle()
        val harness = ClustersHarness(root = Route.Clusters)
        settingsTest(saved, harness) { _, viewModel ->
            viewModel.onIntent(ClusterSettingsIntent.EditName("half"))
            viewModel.onIntent(ClusterSettingsIntent.AskRemove)
        }
        settingsTest(saved, harness) { _, viewModel ->
            assertEquals("half", viewModel.state.value.nameDraft)
            assertTrue(viewModel.state.value.confirmRemove)
        }
    }

    @Test
    fun `the app link is off by default and turned on and off for this cluster only`() = runTest(UnconfinedTestDispatcher()) {
        val harness = ClustersHarness(root = Route.Clusters)
        val identity = OidcIdentity(IdentityId("i1"), "https://login.example.com", "kubernetes", listOf("openid"))
        val oidc = Fixtures.cluster(auth = AuthRef.Oidc(identity.id))
        val twin = Fixtures.cluster(id = "twin", name = "twin", code = "TWN", auth = AuthRef.Oidc(identity.id))
        harness.identities.save(identity)
        harness.clusters.save(oidc)
        harness.clusters.save(twin)
        val viewModel = harness.settings(backgroundScope, oidc.id)
        backgroundScope.launch { viewModel.state.collect {} }
        assertEquals(RedirectStyle.LOOPBACK, viewModel.state.value.loginRedirect)

        viewModel.onIntent(ClusterSettingsIntent.SetAppLink(true))
        assertEquals(RedirectStyle.APP_LINK, viewModel.state.value.loginRedirect)
        assertEquals(RedirectStyle.APP_LINK, harness.clusters.clusters.value.getValue(oidc.id).loginRedirect)
        assertEquals(RedirectStyle.LOOPBACK, harness.clusters.clusters.value.getValue(twin.id).loginRedirect)
        assertEquals(SettingsNotice.Saved, viewModel.state.value.notice)
        assertTrue(harness.prompt.asked.isEmpty(), "the redirect changes no trust, so no re-authentication")
        assertTrue(harness.sessions.renewed.isEmpty(), "the session stays; the next login uses the link")

        viewModel.onIntent(ClusterSettingsIntent.SetAppLink(false))
        assertEquals(RedirectStyle.LOOPBACK, harness.clusters.clusters.value.getValue(oidc.id).loginRedirect)
    }

    /** A database that refuses the save says so on the screen; it no longer ends the app. */
    @Test
    fun `a save the database refuses is a notice on the screen`() = runTest(UnconfinedTestDispatcher()) {
        val harness = ClustersHarness(root = Route.Clusters)
        val identity = OidcIdentity(IdentityId("i1"), "https://login.example.com", "kubernetes", listOf("openid"))
        val oidc = Fixtures.cluster(auth = AuthRef.Oidc(identity.id))
        harness.identities.save(identity)
        harness.clusters.save(oidc)
        val viewModel = harness.settings(backgroundScope, oidc.id)
        backgroundScope.launch { viewModel.state.collect {} }
        harness.clusters.failSave = KubeFailure.Unexpected("disk full")

        viewModel.onIntent(ClusterSettingsIntent.SetAppLink(true))
        val failed = assertIs<SettingsNotice.Failed>(viewModel.state.value.notice)
        assertEquals(KubeFailure.LocalData(saving = true), failed.failure)
        assertEquals(RedirectStyle.LOOPBACK, harness.clusters.clusters.value.getValue(oidc.id).loginRedirect)
    }

    @Test
    fun `a cluster without OIDC has no login redirect to change`() = settingsTest { harness, viewModel ->
        assertNull(viewModel.state.value.loginRedirect)
        viewModel.onIntent(ClusterSettingsIntent.SetAppLink(true))
        assertEquals(RedirectStyle.LOOPBACK, harness.clusters.clusters.value.getValue(lab.id).loginRedirect)
        assertNull(viewModel.state.value.notice)
    }

    @Test
    fun `the links open trust and login`() = settingsTest { harness, viewModel ->
        viewModel.onIntent(ClusterSettingsIntent.OpenTrust)
        assertEquals(Route.ServerTrust(lab.id), harness.navigator.stack.value.top)
        viewModel.onIntent(ClusterSettingsIntent.Back)
        viewModel.onIntent(ClusterSettingsIntent.OpenLogin)
        assertEquals(Route.ClusterLogin(lab.id), harness.navigator.stack.value.top)
    }

    @Test
    fun `the list opens settings and the add flow`() = runTest(UnconfinedTestDispatcher()) {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.clusters.save(lab)
        val list = harness.list(backgroundScope)
        backgroundScope.launch { list.state.collect {} }
        assertEquals(listOf("homelab"), list.state.value.clusters.map { it.name })
        list.onIntent(ClusterListIntent.Open(lab.id))
        assertEquals(Route.ClusterSettings(lab.id), harness.navigator.stack.value.top)
        list.onIntent(ClusterListIntent.Add)
        assertEquals(Route.ImportCluster, harness.navigator.stack.value.top)
    }

    @Test
    fun `choosing Type is saved and shown without re-authentication`() = settingsTest { harness, viewModel ->
        assertEquals(ConfirmationState(HoldAnswer.HOLD), viewModel.state.value.confirmation)
        viewModel.onIntent(ClusterSettingsIntent.SetHoldAnswer(HoldAnswer.TYPE))
        assertEquals(HoldAnswer.TYPE, harness.clusterSettings.holdAnswer(lab.id))
        assertEquals(ConfirmationState(HoldAnswer.TYPE), viewModel.state.value.confirmation)
        assertEquals(SettingsNotice.Saved, viewModel.state.value.notice)
        assertFalse(viewModel.state.value.busy)
        assertEquals(emptyList(), harness.prompt.asked, "neither way is the weaker one")
    }

    @Test
    fun `a damaged document shows Type and takes no choice`() = settingsTest { harness, viewModel ->
        harness.clusterSettings.damage(lab.id)
        assertEquals(ConfirmationState(HoldAnswer.UNREADABLE, damaged = true), viewModel.state.value.confirmation)
        viewModel.onIntent(ClusterSettingsIntent.SetHoldAnswer(HoldAnswer.HOLD))
        assertIs<SettingsNotice.Failed>(viewModel.state.value.notice)
        assertEquals(HoldAnswer.UNREADABLE, viewModel.state.value.confirmation?.answer)
    }

    private fun ClusterSettingsViewModel.charts() = assertNotNull(state.value.charts)

    @Test
    fun `the charts are automatic by default and change without re-authentication and opening the page sends nothing`() =
        settingsTest { harness, viewModel ->
            assertEquals(ChartsState(), viewModel.charts())
            assertNull(viewModel.charts().warns, "nothing to put away before anything was looked for")
            assertTrue(harness.sessions.opened.isEmpty())
            harness.prompt.cancel = true
            for (mode in listOf(PrometheusMode.OFF, PrometheusMode.CUSTOM, PrometheusMode.AUTOMATIC)) {
                viewModel.onIntent(ClusterSettingsIntent.SetChartsMode(mode))
                assertEquals(mode, viewModel.charts().setting.mode)
                assertEquals(SettingsNotice.Saved, viewModel.state.value.notice)
            }
            assertTrue(harness.sessions.opened.isEmpty())
        }

    @Test
    fun `Look again asks the cluster and its warning can be put away and brought back`() = settingsTest { harness, viewModel ->
        viewModel.onIntent(ClusterSettingsIntent.LookAgain)
        assertEquals(DetectionStatus.Done(PrometheusDetection.NotInstalled), viewModel.charts().detection)
        assertEquals(true, viewModel.charts().warns)
        viewModel.onIntent(ClusterSettingsIntent.SetChartsWarning(false))
        assertEquals(PrometheusWarning.NOT_INSTALLED, harness.clusterSettings.prometheus(lab.id).dismissed)
        assertEquals(false, viewModel.charts().warns)
        viewModel.onIntent(ClusterSettingsIntent.SetChartsWarning(true))
        assertNull(harness.clusterSettings.prometheus(lab.id).dismissed)

        harness.sessions.failures[lab.id] = KubeFailure.VaultLocked
        viewModel.onIntent(ClusterSettingsIntent.LookAgain)
        assertEquals(SettingsNotice.Failed(KubeFailure.VaultLocked), viewModel.state.value.notice)
    }

    /** The detail shows a warning that follows charts whatever was put away, so there is no switch that says otherwise. */
    @Test
    fun `a warning that follows charts in the same session cannot be put away here either`() = settingsTest { harness, viewModel ->
        val port = harness.sessions.session(lab.id).prometheus
        port.services[PrometheusLimits.NAME_SELECTOR] = Outcome.Success(listOf(FakePrometheus.service("m", "prometheus", "web" to 9090)))
        val pod = UsageTarget.Pod("shop", "api-1")
        val charts = ObservePrometheus(harness.sessions, harness.clusterSettings, harness.detections, FakePrometheusDecoder(), harness.time)
        assertIs<PrometheusState.Ready>(charts(lab.id, pod).first { it != PrometheusState.Loading })
        port.services.clear()
        viewModel.onIntent(ClusterSettingsIntent.LookAgain)
        assertEquals(PrometheusDetection.NotInstalled, viewModel.charts().detected)
        assertNull(viewModel.charts().warns)
        viewModel.onIntent(ClusterSettingsIntent.SetChartsWarning(false))
        assertNull(harness.clusterSettings.prometheus(lab.id).dismissed, "nothing is stored that the detail would not follow")
        // One put away before can be brought back, and nothing else be put in its place.
        harness.clusterSettings.setPrometheus(lab.id, PrometheusSetting(dismissed = PrometheusWarning.SEVERAL))
        assertEquals(false, viewModel.charts().warns)
        val warning = assertIs<PrometheusState.Warning>(charts(lab.id, pod).first { it is PrometheusState.Warning })
        assertFalse(warning.dismissible)
    }

    @Test
    fun `an endpoint says what is wrong with it and is asked as soon as it is saved`() = settingsTest { harness, viewModel ->
        viewModel.onIntent(ClusterSettingsIntent.SetChartsMode(PrometheusMode.CUSTOM))
        viewModel.type("Monitoring ", "prometheus", "70000", "select")
        assertEquals("monitoring", viewModel.charts().endpointDraft.namespace)
        viewModel.onIntent(ClusterSettingsIntent.SaveEndpoint)
        assertEquals(setOf(PrometheusEndpointField.PORT, PrometheusEndpointField.PATH_PREFIX), viewModel.charts().endpointErrors)
        assertNull(harness.clusterSettings.prometheus(lab.id).endpoint)

        viewModel.type("monitoring", "prometheus", "web", "")
        assertTrue(viewModel.charts().endpointErrors.isEmpty())
        assertTrue(harness.sessions.opened.isEmpty())
        viewModel.onIntent(ClusterSettingsIntent.SaveEndpoint)
        assertEquals(PrometheusSetting(PrometheusMode.CUSTOM, endpoint), harness.clusterSettings.prometheus(lab.id))
        assertEquals(listOf("probe monitoring/prometheus:web"), harness.sessions.session(lab.id).prometheus.calls)
        assertEquals(DetectionStatus.Done(PrometheusDetection.Found(endpoint, FoundBy.CUSTOM)), viewModel.charts().detection)
        assertFalse(viewModel.charts().endpointChanged)
        // The answer stands in the section; a notice at the top of the page would cover it.
        assertNull(viewModel.state.value.notice)
    }

    @Test
    fun `one of several is used only when it is chosen`() = settingsTest { harness, viewModel ->
        val port = harness.sessions.session(lab.id).prometheus
        port.services[PrometheusLimits.NAME_SELECTOR] = Outcome.Success(
            listOf("monitoring", "team").map { FakePrometheus.service(it, "prometheus", "web" to 9090) },
        )
        viewModel.onIntent(ClusterSettingsIntent.LookAgain)
        assertIs<PrometheusDetection.Ambiguous>(viewModel.charts().detected)
        assertTrue(port.calls.none { it.startsWith("probe") })
        viewModel.onIntent(ClusterSettingsIntent.UseCandidate(endpoint))
        assertEquals(PrometheusSetting(PrometheusMode.CUSTOM, endpoint), viewModel.charts().setting)
        assertEquals("probe monitoring/prometheus:web", port.calls.last())
    }

    @Test
    fun `a typed endpoint survives the process and damaged settings refuse every change`() {
        val saved = SavedStateHandle()
        settingsTest(saved) { _, viewModel ->
            viewModel.onIntent(ClusterSettingsIntent.SetChartsMode(PrometheusMode.CUSTOM))
            viewModel.type("monitoring", "prometheus", "web", "")
        }
        settingsTest(saved) { harness, viewModel ->
            assertEquals(endpoint, viewModel.charts().endpointDraft)
            harness.clusterSettings.damage(lab.id)
            assertTrue(viewModel.charts().damaged)
            viewModel.onIntent(ClusterSettingsIntent.SetChartsMode(PrometheusMode.OFF))
            assertIs<SettingsNotice.Failed>(viewModel.state.value.notice)
        }
    }

    private val endpoint = PrometheusEndpoint("monitoring", "prometheus", "web")

    private fun ClusterSettingsViewModel.type(namespace: String, service: String, port: String, path: String) =
        PrometheusEndpointField.entries.zip(listOf(namespace, service, port, path)).forEach { (field, text) ->
            onIntent(ClusterSettingsIntent.EditEndpoint(field, text))
        }

    @Test
    fun `saving keeps the number of the last change`() = settingsTest { harness, viewModel ->
        viewModel.onIntent(ClusterSettingsIntent.EditName("attic", edit = 7))
        viewModel.onIntent(ClusterSettingsIntent.EditCode("ATT", edit = 9))
        viewModel.onIntent(ClusterSettingsIntent.SaveName)
        assertEquals(SettingsNotice.Saved, viewModel.state.value.notice)
        assertFalse(viewModel.state.value.busy)
        assertEquals("attic", harness.clusters.clusters.value.getValue(lab.id).name)
        assertEquals("attic", viewModel.state.value.nameDraft)
        assertEquals(9, viewModel.state.value.typed, "a lower one would leave the fields waiting for an answer")
    }

    /** The letters typed during the save are not saved, so nothing says so and Save stays. */
    @Test
    fun `a name typed while it is saved stays and is not called saved`() = settingsTest { harness, viewModel ->
        val stored = CompletableDeferred<Unit>()
        harness.beforeSave = { stored.await() }
        viewModel.onIntent(ClusterSettingsIntent.EditName("attic", edit = 1))
        viewModel.onIntent(ClusterSettingsIntent.SaveName)
        viewModel.onIntent(ClusterSettingsIntent.EditName("attic 2", edit = 2))
        assertTrue(viewModel.state.value.busy)
        stored.complete(Unit)

        val state = viewModel.state.value
        assertEquals("attic", harness.clusters.clusters.value.getValue(lab.id).name)
        assertEquals("attic 2", state.nameDraft)
        assertNull(state.notice)
        assertTrue(state.nameChanged && !state.busy, "Save can be tapped")

        viewModel.onIntent(ClusterSettingsIntent.SaveName)
        assertEquals("attic 2", harness.clusters.clusters.value.getValue(lab.id).name)
        assertEquals(SettingsNotice.Saved, viewModel.state.value.notice)
        viewModel.onIntent(ClusterSettingsIntent.EditName("attic 3", edit = 3))
        assertNull(viewModel.state.value.notice, "it was about the name before")
    }

    private fun demoTest(vararg others: ClusterConfig, block: suspend TestScope.(ClustersHarness, ClusterSettingsViewModel) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val harness = ClustersHarness(root = Route.Clusters)
            (others.toList() + ClustersHarness.DEMO).forEach(harness::seed)
            harness.navigator.drill(Route.ClusterSettings(ClusterId.DEMO))
            val viewModel = harness.settings(backgroundScope, ClusterId.DEMO)
            backgroundScope.launch { viewModel.state.collect {} }
            block(harness, viewModel)
        }

    @Test
    fun `the demo has no charts to set`() = demoTest { _, viewModel ->
        assertEquals(true, viewModel.state.value.cluster?.demo)
        assertNull(viewModel.state.value.charts)
        assertNotNull(viewModel.state.value.confirmation, "how its writes are confirmed can be tried")
    }

    @Test
    fun `removing the demo as the only cluster leads to the empty Home`() = demoTest { harness, viewModel ->
        viewModel.onIntent(ClusterSettingsIntent.AskRemove)
        viewModel.onIntent(ClusterSettingsIntent.ConfirmRemove)
        assertTrue(harness.clusters.clusters.value.isEmpty())
        assertEquals(DrillStack(Route.Home), harness.navigator.stack.value)
    }

    @Test
    fun `removing the demo beside another cluster leads to the list`() = demoTest(lab) { harness, viewModel ->
        viewModel.onIntent(ClusterSettingsIntent.AskRemove)
        viewModel.onIntent(ClusterSettingsIntent.ConfirmRemove)
        assertEquals(setOf(lab.id), harness.clusters.clusters.value.keys)
        assertEquals(DrillStack(Route.Clusters), harness.navigator.stack.value)
    }
}
