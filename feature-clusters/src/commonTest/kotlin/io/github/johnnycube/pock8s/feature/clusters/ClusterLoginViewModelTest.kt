package io.github.johnnycube.pock8s.feature.clusters

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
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
import kotlin.time.Duration

/** Consent before a token goes to a new server, the login wait, and the identity's three states. */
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
    fun `the login takes the redirect the cluster chose and loopback unless the app link is on`() {
        val fake = FakeOidcLogin()
        loginTest(fake) { harness, viewModel ->
            viewModel.onIntent(ClusterLoginIntent.Login)
            harness.navigator.drill(Route.ClusterLogin(lab.id))
            harness.useCases.changeLoginRedirect(lab.id, RedirectStyle.APP_LINK)
            assertEquals(RedirectStyle.APP_LINK, viewModel.state.value.identity?.redirect)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(listOf(RedirectStyle.LOOPBACK, RedirectStyle.APP_LINK), fake.redirects)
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

    /** Keycloak at home, Android 17, and the user has not been asked yet. */
    @Test
    fun `a provider on the local network offers the permission and logs in once it is given`() {
        val fake = FakeOidcLogin()
        loginTest(fake) { harness, viewModel ->
            harness.localNetwork.permission = LocalNetworkPermission.NOT_ASKED
            harness.localNetwork.localNames += "login.example.com"
            harness.localNetwork.onRequest = LocalNetworkPermission.DENIED
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(LocalNetworkPermission.NOT_ASKED, viewModel.state.value.localNetwork?.permission)
            assertEquals("login.example.com", viewModel.state.value.localNetwork?.server?.host)
            assertEquals(IdentityStatus.LoginRequired, viewModel.state.value.status, "no login failed")

            viewModel.onIntent(ClusterLoginIntent.GrantLocalNetwork)
            assertEquals(LocalNetworkPermission.DENIED, viewModel.state.value.localNetwork?.permission)
            assertTrue(fake.logins.isEmpty())

            harness.localNetwork.onRequest = LocalNetworkPermission.GRANTED
            viewModel.onIntent(ClusterLoginIntent.GrantLocalNetwork)
            assertNull(viewModel.state.value.localNetwork)
            assertEquals(listOf(identity.id), fake.logins)
            assertEquals(2, harness.localNetwork.requests)
        }
    }

    @Test
    fun `a session that is active stays the status while the provider needs the permission`() {
        val fake = FakeOidcLogin()
        fake.sessionOf(identity.id).value = IdentitySession.Active(null, account = "ada@example.com")
        loginTest(fake) { harness, viewModel ->
            harness.localNetwork.permission = LocalNetworkPermission.DENIED_PERMANENTLY
            harness.localNetwork.localNames += "login.example.com"
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(IdentityStatus.LoggedIn("ada@example.com", null), viewModel.state.value.status)
            assertNull(viewModel.state.value.reloginFailure)
            assertNotNull(viewModel.state.value.localNetwork)
            viewModel.onIntent(ClusterLoginIntent.GrantLocalNetwork)
            assertEquals(1, harness.localNetwork.settingsOpened)
            assertEquals(listOf(identity.id), fake.logins)
        }
    }

    @Test
    fun `granting without a denial does nothing`() = loginTest { harness, viewModel ->
        viewModel.onIntent(ClusterLoginIntent.GrantLocalNetwork)
        assertEquals(0, harness.localNetwork.requests)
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
    fun `a failed login over an active session stays visible next to the old session`() {
        val fake = FakeOidcLogin()
        val old = IdentitySession.Active(null, account = "ada@example.com")
        fake.sessionOf(identity.id).value = old
        loginTest(fake) { _, viewModel ->
            val failure = KubeFailure.LoginFailed(LoginStage.NOT_RETURNED)
            fake.loginResult = Outcome.Failure(failure)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(IdentityStatus.LoggedIn("ada@example.com", null), viewModel.state.value.status, "the old session is still in use")
            assertEquals(failure, viewModel.state.value.reloginFailure, "nothing is hidden silently")

            fake.loginResult = Outcome.Success(Unit)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertNull(viewModel.state.value.reloginFailure)
        }
    }

    @Test
    fun `a session that became active after a failed first login answers the failure`() {
        val fake = FakeOidcLogin()
        loginTest(fake) { _, viewModel ->
            fake.loginResult = Outcome.Failure(KubeFailure.LoginFailed(LoginStage.EXCHANGE_UNREACHABLE))
            viewModel.onIntent(ClusterLoginIntent.Login)
            fake.sessionOf(identity.id).value = IdentitySession.Active(null, account = "ada@example.com")
            assertEquals(IdentityStatus.LoggedIn("ada@example.com", null), viewModel.state.value.status)
            assertNull(viewModel.state.value.reloginFailure, "a login for another cluster of the identity answered it")
        }
    }

    @Test
    fun `a login that stopped keeps its stage for the screen`() {
        val oidc = FakeOidcLogin()
        loginTest(oidc) { _, viewModel ->
            val failure = KubeFailure.LoginFailed(LoginStage.EXCHANGE_UNREACHABLE)
            oidc.loginResult = Outcome.Failure(failure)
            viewModel.onIntent(ClusterLoginIntent.Login)
            assertEquals(IdentityStatus.Rejected(failure), viewModel.state.value.status)
            assertEquals(LoginPhase.Idle, viewModel.state.value.phase)
        }
    }

    /** Process death while the browser is open: a new ViewModel on the same saved state says the login is gone. */
    @Test
    fun `a login that the process did not survive says so once`() = runTest(UnconfinedTestDispatcher()) {
        val pending = CompletableDeferred<Outcome<Unit>>()
        val fake = FakeOidcLogin()
        val slow = object : OidcLogin by fake {
            override suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> = pending.await()
        }
        val harness = ClustersHarness(slow, root = Route.ClusterLogin(lab.id))
        harness.clusters.save(lab)
        harness.identities.save(identity)
        val saved = SavedStateHandle()
        val first = harness.login(backgroundScope, lab.id, saved)
        backgroundScope.launch { first.state.collect {} }
        first.onIntent(ClusterLoginIntent.Login)
        assertEquals(LoginPhase.Waiting, first.state.value.phase)

        val second = harness.login(backgroundScope, lab.id, saved)
        backgroundScope.launch { second.state.collect {} }
        assertEquals(IdentityStatus.Lost, second.state.value.status)
        assertEquals(LoginPhase.Idle, second.state.value.phase)

        val third = harness.login(backgroundScope, lab.id, saved)
        backgroundScope.launch { third.state.collect {} }
        assertEquals(IdentityStatus.LoginRequired, third.state.value.status, "said once, not after every restart")
    }

    /** A restored flag next to an active session (the old one, or a login that finished just before the process ended). */
    @Test
    fun `a lost login does not hide an active session`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeOidcLogin()
        fake.sessionOf(identity.id).value = IdentitySession.Active(null, account = "ada@example.com")
        val harness = ClustersHarness(fake, root = Route.ClusterLogin(lab.id))
        harness.clusters.save(lab)
        harness.identities.save(identity)
        val saved = SavedStateHandle(mapOf(ClusterLoginViewModel.LOGIN_IN_PROGRESS to true))
        val viewModel = harness.login(backgroundScope, lab.id, saved)
        backgroundScope.launch { viewModel.state.collect {} }
        assertEquals(IdentityStatus.LoggedIn("ada@example.com", null), viewModel.state.value.status)
        assertTrue(viewModel.state.value.lostUnderSession, "the lost login is still said, under the session")
    }

    @Test
    fun `a login that ended or was cancelled leaves nothing for the next process`() = runTest(UnconfinedTestDispatcher()) {
        val pending = CompletableDeferred<Outcome<Unit>>()
        val fake = FakeOidcLogin()
        val slow = object : OidcLogin by fake {
            override suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> = pending.await()
        }
        val harness = ClustersHarness(slow, root = Route.ClusterLogin(lab.id))
        harness.clusters.save(lab)
        harness.identities.save(identity)
        val saved = SavedStateHandle()
        val first = harness.login(backgroundScope, lab.id, saved)
        backgroundScope.launch { first.state.collect {} }
        first.onIntent(ClusterLoginIntent.Login)
        first.onIntent(ClusterLoginIntent.CancelLogin)
        val second = harness.login(backgroundScope, lab.id, saved)
        backgroundScope.launch { second.state.collect {} }
        assertEquals(IdentityStatus.LoginRequired, second.state.value.status)

        second.onIntent(ClusterLoginIntent.Login)
        pending.complete(Outcome.Failure(KubeFailure.Unauthorized))
        val third = harness.login(backgroundScope, lab.id, saved)
        backgroundScope.launch { third.state.collect {} }
        assertEquals(IdentityStatus.LoginRequired, third.state.value.status)
    }

    @Test
    fun `the wait can be cancelled`() = runTest(UnconfinedTestDispatcher()) {
        val pending = CompletableDeferred<Outcome<Unit>>()
        val fake = FakeOidcLogin()
        val slow = object : OidcLogin by fake {
            override suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> = pending.await()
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
