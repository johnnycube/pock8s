package io.github.johnnycube.pock8s.feature.clusters

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListIntent
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsIntent
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsViewModel
import io.github.johnnycube.pock8s.feature.clusters.settings.SettingsNotice
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
        harness.clusters.save(Fixtures.cluster(id = "b", name = "edge", code = "EDG"))
        viewModel.onIntent(ClusterSettingsIntent.EditName("EDGE"))
        viewModel.onIntent(ClusterSettingsIntent.SaveName)
        assertEquals(setOf(ClusterViolation.DUPLICATE_NAME), viewModel.state.value.nameErrors)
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
}
