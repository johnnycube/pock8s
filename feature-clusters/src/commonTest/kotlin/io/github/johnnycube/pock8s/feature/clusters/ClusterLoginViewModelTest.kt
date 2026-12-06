package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginIntent
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginViewModel
import io.github.johnnycube.pock8s.feature.clusters.login.IdentityStatus
import io.github.johnnycube.pock8s.feature.clusters.login.LoginPhase
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M2-4 (UI): consent before a token goes to a new server, the login wait, and the identity's three states. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClusterLoginViewModelTest {
    private val identity = OidcIdentity(IdentityId("i1"), "https://login.example.com/realms/ops", "kubernetes", listOf("openid"))
    private val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity.id))

    private fun loginTest(
        oidc: FakeOidcLogin = FakeOidcLogin(),
        block: suspend TestScope.(ClustersHarness, ClusterLoginViewModel) -> Unit,
    ) =
        runTest(UnconfinedTestDispatcher()) {
            val harness = ClustersHarness(oidc, root = Route.ClusterSettings(lab.id))
            harness.clusters.save(lab)
            harness.identities.save(identity)
            harness.clusters.save(Fixtures.cluster(id = "b", name = "b", auth = AuthRef.Oidc(identity.id)))
            harness.navigator.drill(Route.ClusterLogin(lab.id))
            val viewModel = harness.login(backgroundScope, lab.id)
            backgroundScope.launch { viewModel.state.collect {} }
            block(harness, viewModel)
        }

    @Test
    fun `consent names the issuer and the server and the clusters sharing the identity before login`() = loginTest { harness, viewModel ->
        val state = viewModel.state.value
        assertTrue(state.needsConsent)
        val shown = assertNotNull(state.identity)
        assertEquals("login.example.com", shown.issuerHost)
        assertEquals(lab.endpoint.origin, shown.server)
        assertEquals(1, shown.otherClusters)

        viewModel.onIntent(ClusterLoginIntent.AllowServer)

        assertFalse(viewModel.state.value.needsConsent)
        assertEquals(setOf(lab.endpoint.origin), harness.consent.origins(identity.id))
    }

    @Test
    fun `declining consent leaves the server off the list and goes back`() = loginTest { harness, viewModel ->
        viewModel.onIntent(ClusterLoginIntent.DenyServer)
        assertTrue(harness.consent.origins(identity.id).isEmpty())
        assertEquals(Route.ClusterSettings(lab.id), harness.navigator.stack.value.top)
    }

    @Test
    fun `logging in ends logged in with the account`() {
        val fake = FakeOidcLogin()
        loginTest(fake) { _, viewModel ->
            assertEquals(IdentityStatus.LoginRequired, viewModel.state.value.status)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(listOf(identity.id), fake.logins)
            fake.sessionOf(identity.id).value = IdentitySession.Active(null, account = "ada@example.com")
            assertEquals(IdentityStatus.LoggedIn("ada@example.com", null), viewModel.state.value.status)
            assertEquals(LoginPhase.Idle, viewModel.state.value.phase)
        }
    }

    @Test
    fun `a successful login returns to the screen that needed it`() {
        val fake = FakeOidcLogin()
        loginTest(fake) { harness, viewModel ->
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(Route.ClusterSettings(lab.id), harness.navigator.stack.value.top)
            assertEquals(setOf(lab.id, ClusterId("b")), harness.sessions.renewed.toSet(), "every cluster of the identity reconnects")
        }
    }

    @Test
    fun `a consent for an identity that is already logged in returns at once`() {
        val fake = FakeOidcLogin()
        fake.sessionOf(identity.id).value = IdentitySession.Active(null, account = "ada@example.com")
        loginTest(fake) { harness, viewModel ->
            viewModel.onIntent(ClusterLoginIntent.AllowServer)
            assertEquals(Route.ClusterSettings(lab.id), harness.navigator.stack.value.top)
        }
    }

    @Test
    fun `a consent without a login stays for the login`() = loginTest { harness, viewModel ->
        viewModel.onIntent(ClusterLoginIntent.AllowServer)
        assertEquals(Route.ClusterLogin(lab.id), harness.navigator.stack.value.top)
        assertEquals(IdentityStatus.LoginRequired, viewModel.state.value.status)
    }

    @Test
    fun `a login the lock cut off says so after the unlock and offers the login again`() {
        val fake = FakeOidcLogin()
        fake.sessionOf(identity.id).value = IdentitySession.Active(null, account = "ada@example.com")
        loginTest(fake) { harness, viewModel ->
            fake.loginResult = Outcome.Failure(KubeFailure.VaultLocked)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(IdentityStatus.Interrupted, viewModel.state.value.status, "shown even over the older session")
            assertEquals(LoginPhase.Idle, viewModel.state.value.phase)
            assertEquals(Route.ClusterLogin(lab.id), harness.navigator.stack.value.top)

            fake.loginResult = Outcome.Success(Unit)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(IdentityStatus.LoggedIn(null, null), viewModel.state.value.status)
        }
    }

    @Test
    fun `a refused login is shown as rejected and a cancelled one is not`() {
        val oidc = FakeOidcLogin()
        loginTest(oidc) { _, viewModel ->
            oidc.loginResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(IdentityStatus.LoginRequired, viewModel.state.value.status)

            oidc.loginResult = Outcome.Failure(KubeFailure.Unauthorized)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(IdentityStatus.Rejected(KubeFailure.Unauthorized), viewModel.state.value.status)
        }
    }

    @Test
    fun `the wait can be cancelled`() = runTest(UnconfinedTestDispatcher()) {
        val pending = CompletableDeferred<Outcome<Unit>>()
        val fake = FakeOidcLogin()
        val slow = object : OidcLogin by fake {
            override suspend fun login(identity: OidcIdentity): Outcome<Unit> = pending.await()
        }
        val harness = ClustersHarness(slow, root = Route.ClusterLogin(lab.id))
        harness.clusters.save(lab)
        harness.identities.save(identity)
        val viewModel = harness.login(backgroundScope, lab.id)
        backgroundScope.launch { viewModel.state.collect {} }

        viewModel.onIntent(ClusterLoginIntent.Login)
        assertEquals(LoginPhase.Waiting, viewModel.state.value.phase)
        viewModel.onIntent(ClusterLoginIntent.CancelLogin)
        assertEquals(LoginPhase.Idle, viewModel.state.value.phase)
        assertNull(viewModel.state.value.lastFailure)
    }

    @Test
    fun `a token cluster has no identity to log in`() = runTest(UnconfinedTestDispatcher()) {
        val harness = ClustersHarness()
        harness.clusters.save(Fixtures.cluster())
        val viewModel = harness.login(backgroundScope, Fixtures.cluster().id)
        backgroundScope.launch { viewModel.state.collect {} }
        assertTrue(viewModel.state.value.loaded)
        assertNull(viewModel.state.value.identity)
        viewModel.onIntent(ClusterLoginIntent.Login)
    }
}
