package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.TrustVerdict
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustIntent
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustViewModel
import io.github.johnnycube.pock8s.feature.clusters.trust.TrustNotice
import io.github.johnnycube.pock8s.feature.clusters.trust.TrustPhase
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val first = CaFingerprint("aa".repeat(32))
private val other = CaFingerprint("bb".repeat(32))

/** Decision 0001, trust on first use: the fingerprint is pinned only on confirmation, a change blocks until accepted. */
@OptIn(ExperimentalCoroutinesApi::class)
class ServerTrustViewModelTest {
    private fun trustTest(
        pin: CaFingerprint?,
        presented: Outcome<ProbeResult>,
        block: suspend TestScope.(ClustersHarness, ServerTrustViewModel) -> Unit,
    ) =
        runTest(UnconfinedTestDispatcher()) {
            val harness = ClustersHarness()
            harness.clusters.save(Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, pin = pin))))
            harness.probe.default = presented
            val viewModel = harness.trust(backgroundScope, lab)
            backgroundScope.launch { viewModel.state.collect {} }
            block(harness, viewModel)
        }

    private val lab = Fixtures.cluster().id

    private fun ClustersHarness.stored(): ClusterConfig = clusters.clusters.value.getValue(lab)

    private fun ServerTrustViewModel.verdict(): TrustVerdict = assertIs<TrustPhase.Checked>(state.value.phase).check.verdict

    @Test
    fun `a first fingerprint is shown with the version and pinned only on confirmation`() =
        trustTest(null, Outcome.Success(ProbeResult(first, "v1.33.2+k3s1"))) { harness, viewModel ->
            val check = assertIs<TrustPhase.Checked>(viewModel.state.value.phase).check
            assertEquals(TrustVerdict.FIRST_USE, check.verdict)
            assertEquals(first, check.presented)
            assertEquals("v1.33.2+k3s1", check.serverVersion)
            assertNull(harness.stored().endpoint.pin)

            viewModel.onIntent(ServerTrustIntent.Pin)

            assertEquals(first, harness.stored().endpoint.pin)
            assertEquals(TrustVerdict.MATCHES_PIN, viewModel.verdict())
            assertEquals(TrustNotice.PINNED, viewModel.state.value.notice)
        }

    /** Owner decision of 22 December 2026: a list that met the unpinned cluster opened this screen; after the pin it is back. */
    @Test
    fun `a first pin returns to the cluster screen that opened the trust screen`() =
        trustTest(null, Outcome.Success(ProbeResult(first))) { harness, viewModel ->
            val list = Route.ResourceList(lab, GroupKind.POD, NamespaceScope.All)
            harness.navigator.reset(Route.Home)
            harness.navigator.drill(list)
            harness.navigator.drill(Route.ServerTrust(lab))

            viewModel.onIntent(ServerTrustIntent.Pin)

            assertEquals(first, harness.stored().endpoint.pin)
            assertEquals(list, harness.navigator.stack.value.top)
        }

    @Test
    fun `a first pin from the cluster's settings stays on the trust screen with its notice`() =
        trustTest(null, Outcome.Success(ProbeResult(first))) { harness, viewModel ->
            harness.navigator.reset(Route.Home)
            harness.navigator.drill(Route.ClusterSettings(lab))
            harness.navigator.drill(Route.ServerTrust(lab))

            viewModel.onIntent(ServerTrustIntent.Pin)

            assertEquals(Route.ServerTrust(lab), harness.navigator.stack.value.top)
            assertEquals(TrustNotice.PINNED, viewModel.state.value.notice)
        }

    @Test
    fun `a changed CA keeps the old pin and offers no pin button`() =
        trustTest(first, Outcome.Success(ProbeResult(other))) { harness, viewModel ->
            val check = assertIs<TrustPhase.Checked>(viewModel.state.value.phase).check
            assertEquals(TrustVerdict.CA_CHANGED, check.verdict)
            assertEquals(first, check.pinned)
            assertEquals(other, check.presented)

            viewModel.onIntent(ServerTrustIntent.Pin)
            assertEquals(first, harness.stored().endpoint.pin)
        }

    @Test
    fun `accepting a changed CA needs re-authentication for exactly that change`() =
        trustTest(first, Outcome.Success(ProbeResult(other))) { harness, viewModel ->
            viewModel.onIntent(ServerTrustIntent.AcceptChange)
            assertIs<ReauthPurpose.ChangeSecuritySettings>(harness.prompt.asked.single())
            assertEquals(other, harness.stored().endpoint.pin)
            assertEquals(TrustNotice.CHANGE_ACCEPTED, viewModel.state.value.notice)
            assertEquals(TrustVerdict.MATCHES_PIN, viewModel.verdict())
        }

    @Test
    fun `a cancelled prompt leaves the cluster blocked`() =
        trustTest(first, Outcome.Failure(KubeFailure.CaChanged(first, other))) { harness, viewModel ->
            assertEquals(TrustVerdict.CA_CHANGED, viewModel.verdict())
            harness.prompt.cancel = true
            viewModel.onIntent(ServerTrustIntent.AcceptChange)
            assertEquals(first, harness.stored().endpoint.pin)
            assertEquals(TrustNotice.CANCELLED, viewModel.state.value.notice)
            assertEquals(TrustVerdict.CA_CHANGED, viewModel.verdict())
        }

    @Test
    fun `an unreachable server is a failure that can be retried`() =
        trustTest(null, Outcome.Failure(KubeFailure.Unreachable("connection refused"))) { harness, viewModel ->
            assertIs<TrustPhase.Failed>(viewModel.state.value.phase)
            harness.probe.default = Outcome.Success(ProbeResult(first))
            viewModel.onIntent(ServerTrustIntent.Check)
            assertEquals(TrustVerdict.FIRST_USE, viewModel.verdict())
            assertEquals(2, harness.probe.probes.size)
        }

    @Test
    fun `skip-verify clusters cannot be pinned`() = runTest(UnconfinedTestDispatcher()) {
        val harness = ClustersHarness()
        harness.clusters.save(Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(Fixtures.Now))))
        harness.probe.default = Outcome.Success(ProbeResult(first))
        val viewModel = harness.trust(backgroundScope, lab)
        backgroundScope.launch { viewModel.state.collect {} }
        assertEquals(TrustVerdict.NOT_PINNABLE, viewModel.verdict())
        viewModel.onIntent(ServerTrustIntent.Pin)
        assertNull(harness.stored().endpoint.pin)
        assertTrue(viewModel.state.value.cluster!!.insecure)
    }

    private fun lanTest(permission: LocalNetworkPermission, block: suspend TestScope.(ClustersHarness, ServerTrustViewModel) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val harness = ClustersHarness()
            harness.localNetwork.permission = permission
            harness.clusters.save(Fixtures.cluster(endpoint = Fixtures.endpoint("https://192.168.10.100:6443")))
            harness.probe.default = Outcome.Success(ProbeResult(first, "v1.33.2+k3s1"))
            val viewModel = harness.trust(backgroundScope, lab)
            backgroundScope.launch { viewModel.state.collect {} }
            block(harness, viewModel)
        }

    @Test
    fun `a LAN cluster on Android 17 explains first and probes only after access was granted`() =
        lanTest(LocalNetworkPermission.NOT_ASKED) { harness, viewModel ->
            val failure = assertIs<KubeFailure.LocalNetworkDenied>(assertIs<TrustPhase.Failed>(viewModel.state.value.phase).failure)
            assertEquals(LocalNetworkPermission.NOT_ASKED, failure.permission)
            assertEquals(0, harness.localNetwork.requests, "the system dialog waits for the tap")
            assertTrue(harness.probe.probes.isEmpty())

            viewModel.onIntent(ServerTrustIntent.GrantLocalNetwork)

            assertEquals(1, harness.localNetwork.requests)
            assertEquals(TrustVerdict.FIRST_USE, viewModel.verdict())
        }

    @Test
    fun `a denial shows the next step and after dont ask again the settings`() =
        lanTest(LocalNetworkPermission.NOT_ASKED) { harness, viewModel ->
            harness.localNetwork.onRequest = LocalNetworkPermission.DENIED_PERMANENTLY
            viewModel.onIntent(ServerTrustIntent.GrantLocalNetwork)
            val failure = assertIs<KubeFailure.LocalNetworkDenied>(assertIs<TrustPhase.Failed>(viewModel.state.value.phase).failure)
            assertEquals(LocalNetworkPermission.DENIED_PERMANENTLY, failure.permission)

            viewModel.onIntent(ServerTrustIntent.GrantLocalNetwork)

            assertEquals(1, harness.localNetwork.settingsOpened)
            assertEquals(TrustVerdict.FIRST_USE, viewModel.verdict())
        }

    @Test
    fun `below Android 17 a LAN cluster is probed without any prompt`() =
        lanTest(LocalNetworkPermission.NOT_REQUIRED) { harness, viewModel ->
            assertEquals(TrustVerdict.FIRST_USE, viewModel.verdict())
            assertEquals(0, harness.localNetwork.requests + harness.localNetwork.settingsOpened)
        }
}
