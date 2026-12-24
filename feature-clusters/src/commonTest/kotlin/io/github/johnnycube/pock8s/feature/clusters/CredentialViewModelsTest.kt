package io.github.johnnycube.pock8s.feature.clusters

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.add.AddNotice
import io.github.johnnycube.pock8s.feature.clusters.add.MAX_SECRET
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialIntent
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialViewModel
import io.github.johnnycube.pock8s.feature.clusters.credential.ConfirmIdentityIntent
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The two ways back: the phone's prompt for a client key, and a new credential for a lost one. */
@OptIn(ExperimentalCoroutinesApi::class)
class CredentialViewModelsTest {
    private val lab = Fixtures.cluster()
    private val imported = lab.copy(sourceContext = "lab-context")
    private val tokenRef = (lab.auth as AuthRef.Token).vault
    private val certificateRef = VaultRef.forCluster(lab.id, VaultRef.Purpose.CLIENT_CERTIFICATE)

    private fun harness(cluster: ClusterConfig = lab, route: Route) = ClustersHarness(root = Route.ClusterSettings(cluster.id)).apply {
        seed(cluster)
        navigator.drill(route)
    }

    private fun credentialTest(
        cluster: ClusterConfig = lab,
        block: suspend TestScope.(ClustersHarness, ClusterCredentialViewModel) -> Unit,
    ) =
        runTest(UnconfinedTestDispatcher()) {
            val harness = harness(cluster, Route.ClusterCredential(cluster.id))
            val viewModel = harness.credential(backgroundScope, cluster.id)
            backgroundScope.launch { viewModel.state.collect {} }
            block(harness, viewModel)
        }

    private fun ClusterCredentialViewModel.paste() {
        onIntent(ClusterCredentialIntent.Paste(ClustersHarness.FILE_TEXT.reveal()))
        onIntent(ClusterCredentialIntent.SubmitPaste)
    }

    @Test
    fun `the prompt comes at once and passing it renews the cluster and goes back`() = runTest(UnconfinedTestDispatcher()) {
        val harness = harness(route = Route.ConfirmIdentity(lab.id))
        harness.confirm(backgroundScope, lab.id)
        assertEquals(listOf<ReauthPurpose>(ReauthPurpose.UseClientKey(lab.id)), harness.prompt.asked)
        assertEquals(listOf(lab.id), harness.sessions.renewed)
        assertEquals(Route.ClusterSettings(lab.id), harness.navigator.stack.value.top)
    }

    @Test
    fun `a cancelled prompt renews nothing and is not shown again by itself`() = runTest(UnconfinedTestDispatcher()) {
        val harness = harness(route = Route.ConfirmIdentity(lab.id))
        harness.prompt.failure = KubeFailure.AuthenticationCancelled
        val saved = SavedStateHandle()
        val viewModel = harness.confirm(backgroundScope, lab.id, saved)
        backgroundScope.launch { viewModel.state.collect {} }
        assertNull(viewModel.state.value.failure)
        assertFalse(viewModel.state.value.busy)
        harness.confirm(backgroundScope, lab.id, saved)
        assertEquals(1, harness.prompt.asked.size)
        assertEquals(emptyList(), harness.sessions.renewed)

        harness.prompt.failure = KubeFailure.TooManyTries
        viewModel.onIntent(ConfirmIdentityIntent.Confirm)
        assertEquals(KubeFailure.TooManyTries, viewModel.state.value.failure)
        assertEquals(Route.ConfirmIdentity(lab.id), harness.navigator.stack.value.top)
    }

    @Test
    fun `the context the cluster came from gives it its token again`() = credentialTest(imported) { harness, viewModel ->
        harness.file(Fixtures.tokenContext("other", "https://other.example.com:6443"), Fixtures.tokenContext("lab-context"))
        val before = harness.clusters.find(lab.id)
        viewModel.paste()
        assertTrue(harness.vault.entries[tokenRef] is VaultSecret.BearerToken)
        assertEquals(before, harness.clusters.find(lab.id))
        assertEquals(listOf(lab.id), harness.sessions.renewed)
        assertEquals(SecurityEventKind.CREDENTIAL_ADDED, harness.log.events.last().kind)
        assertEquals("token, context lab-context", harness.log.events.last().detail)
        assertEquals(Route.ClusterSettings(lab.id), harness.navigator.stack.value.top)
    }

    /** It may be an admin's, for a cluster that was added with a reader's. */
    @Test
    fun `a single context the cluster did not come from is asked about by its name`() = credentialTest(imported) { harness, viewModel ->
        harness.file(Fixtures.tokenContext("admin"))
        viewModel.paste()
        assertEquals(listOf("admin"), viewModel.state.value.contexts)
        assertTrue(harness.vault.entries.isEmpty())
        viewModel.onIntent(ClusterCredentialIntent.ChooseContext("admin"))
        assertTrue(harness.vault.entries[tokenRef] is VaultSecret.BearerToken)
        assertEquals("token, context admin", harness.log.events.last().detail)
    }

    /** The screen can stand on a restored stack long after the credential came back. */
    @Test
    fun `a credential that is still there is never replaced`() = credentialTest(imported) { harness, viewModel ->
        val working = VaultSecret.BearerToken(SecretValue("working"))
        harness.vault.entries[tokenRef] = working
        harness.file(Fixtures.tokenContext("lab-context"))
        viewModel.paste()
        assertEquals(AddNotice.CredentialStillThere, viewModel.state.value.notice)
        viewModel.onIntent(ClusterCredentialIntent.EditToken("typed"))
        viewModel.onIntent(ClusterCredentialIntent.SubmitToken)
        assertEquals(AddNotice.CredentialStillThere, viewModel.state.value.notice)
        assertTrue(viewModel.state.value.token.isEmpty)
        assertEquals<VaultSecret?>(working, harness.vault.entries[tokenRef])
        assertEquals(emptyList(), harness.sessions.renewed)
        assertTrue(harness.log.events.none { it.kind == SecurityEventKind.CREDENTIAL_ADDED })
    }

    @Test
    fun `another server or another kind of credential is never taken`() = credentialTest { harness, viewModel ->
        val key = ImportedCredential.ClientCertificate("-----BEGIN CERTIFICATE-----", SecretValue("k"))
        harness.file(
            Fixtures.tokenContext("other", "https://other.example.com:6443"),
            ClustersHarness.context("cert", lab.endpoint.server.url, AuthPreview.ClientCertificate, key),
        )
        viewModel.paste()
        assertEquals(AddNotice.NoMatchingContext, viewModel.state.value.notice)
        assertTrue(harness.vault.entries.isEmpty())
        assertEquals(emptyList(), harness.sessions.renewed)
    }

    @Test
    fun `several credentials are asked about and the chosen one is stored`() =
        credentialTest(lab.copy(auth = AuthRef.ClientCertificate(certificateRef))) { harness, viewModel ->
            fun context(name: String) = ClustersHarness.context(
                name,
                lab.endpoint.server.url,
                AuthPreview.ClientCertificate,
                ImportedCredential.ClientCertificate("cert-$name", SecretValue("key-$name")),
            )
            harness.file(context("admin"), context("reader"))
            viewModel.paste()
            assertEquals(listOf("admin", "reader"), viewModel.state.value.contexts)
            assertTrue(harness.vault.entries.isEmpty())
            viewModel.onIntent(ClusterCredentialIntent.ChooseContext("reader"))
            assertEquals("cert-reader", (harness.vault.entries[certificateRef] as VaultSecret.ClientCertificate).certificatePem)
        }

    @Test
    fun `a typed token is stored without its line break`() = credentialTest { harness, viewModel ->
        viewModel.onIntent(ClusterCredentialIntent.EditToken(" sample-token\n"))
        viewModel.onIntent(ClusterCredentialIntent.SubmitToken)
        assertEquals(VaultSecret.BearerToken(SecretValue("sample-token")), harness.vault.entries[tokenRef])
    }

    @Test
    fun `a lock drops what was pasted and typed`() = credentialTest { harness, viewModel ->
        viewModel.onIntent(ClusterCredentialIntent.Paste("secret"))
        viewModel.onIntent(ClusterCredentialIntent.EditToken("secret"))
        harness.vault.lock()
        assertTrue(viewModel.state.value.paste.text.isEmpty)
        assertTrue(viewModel.state.value.token.isEmpty)
    }

    @Test
    fun `a scan that is no kubeconfig says so`() = credentialTest { harness, viewModel ->
        harness.pickers.qr = PickResult.Picked(ClustersHarness.FILE_TEXT)
        harness.reader.result = Outcome.Failure(KubeFailure.InvalidKubeconfig("no"))
        viewModel.onIntent(ClusterCredentialIntent.ScanQr)
        assertEquals(AddNotice.ScanNotKubeconfig, viewModel.state.value.notice)
        harness.pickers.file = PickResult.Failed(PickFailure.UNREADABLE)
        viewModel.onIntent(ClusterCredentialIntent.OpenFile)
        assertEquals(AddNotice.Unreadable, viewModel.state.value.notice)
    }

    @Test
    fun `a removed cluster gets no credential`() = credentialTest { harness, viewModel ->
        harness.clusters.clusters.value = emptyMap()
        viewModel.onIntent(ClusterCredentialIntent.EditToken("t"))
        viewModel.onIntent(ClusterCredentialIntent.SubmitToken)
        assertEquals(AddNotice.Failed(KubeFailure.UnknownCluster(lab.id)), viewModel.state.value.notice)
        assertTrue(harness.vault.entries.isEmpty())
    }

    /** As in the add flow: what is over the limit is refused and not cut. */
    @Test
    fun `nothing of an oversized kubeconfig or token is kept`() = credentialTest { harness, viewModel ->
        viewModel.onIntent(ClusterCredentialIntent.Paste("y".repeat(KubeconfigLimits.MAX_CHARS + 1)))
        viewModel.onIntent(ClusterCredentialIntent.SubmitPaste)
        viewModel.onIntent(ClusterCredentialIntent.EditToken("t".repeat(MAX_SECRET + 1)))
        viewModel.onIntent(ClusterCredentialIntent.SubmitToken)
        val state = viewModel.state.value
        assertTrue(state.paste.text.isEmpty && state.paste.tooLarge)
        assertTrue(state.token.isEmpty && state.tokenTooLarge)
        assertTrue(harness.reader.reads.isEmpty() && harness.vault.entries.isEmpty())
        viewModel.onIntent(ClusterCredentialIntent.EditToken("t"))
        assertFalse(viewModel.state.value.tokenTooLarge)
    }
}
