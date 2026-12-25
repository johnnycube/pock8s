package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.http.AppLinkRedirects
import io.github.johnnycube.kubekmp.auth.http.RedirectReceiver
import io.github.johnnycube.kubekmp.auth.http.RedirectReceiverFactory
import io.github.johnnycube.kubekmp.auth.oidc.CallbackResult
import io.github.johnnycube.kubekmp.transport.CredentialSource
import io.github.johnnycube.kubekmp.transport.Credentials
import io.github.johnnycube.kubekmp.transport.EngineFactory
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LoginSettings
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Instant
import io.github.johnnycube.kubekmp.auth.oidc.OidcIdentity as LibraryIdentity

private const val ISSUER = "https://login.example.com/realms/ops"
private const val NOW = 1_800_000_000L

/**
 * Two identities with the same issuer, client and scopes, as versions up to 0.4.0 stored them for two clusters on one
 * Keycloak client. Whatever the app has stored, they never share a session: each keeps its own tokens and its own
 * servers, also when the other cluster opens while a refresh or a login is under way.
 */
class SameSettingsLoginsTest {
    private val prod = Login("prod", "aa")
    private val staging = Login("staging", "bb")
    private val vault = FakeCredentialVault()
    private val consent = FakeIdentityConsentStore()
    private val browser = FakeLoginBrowser(leavesApp = true)
    private val localNetwork = FakeLocalNetworkAccess()

    /** Hosts whose connections time out, as Android 17 makes them for the local network. */
    private val unreached = mutableSetOf<String>()
    private var tokenEndpoint = "$ISSUER/token"

    /** The provider answers its token endpoint once this completes. */
    private val providerAnswers = CompletableDeferred<Unit>()

    private inner class Login(name: String, ca: String) {
        val identity = OidcIdentity(IdentityId("i-$name"), ISSUER, "kubernetes", listOf("openid", "email"))
        val cluster: ClusterConfig = Fixtures.cluster(
            id = name,
            name = name,
            endpoint = Fixtures.endpoint(
                "https://$name.example:6443",
                TlsMode.Verified(TrustRoots.System, pin = CaFingerprint(ca.repeat(32))),
            ),
            auth = AuthRef.Oidc(identity.id),
        )

        fun tokens(): VaultSecret.OidcTokens? = vault.entries[VaultTokenStore.ref(identity.id)] as? VaultSecret.OidcTokens

        /** Logged in as [subject], with an ID token that is good until [exp]. */
        fun loggedIn(subject: String, exp: Long = NOW + 600) {
            vault.entries[VaultTokenStore.ref(identity.id)] = VaultSecret.OidcTokens(
                refreshToken = SecretValue("refresh-of-$subject"),
                idToken = SecretValue(idToken(subject, exp)),
                expiresAt = Instant.fromEpochSeconds(exp),
                obtainedAt = Instant.fromEpochSeconds(NOW - 3_600),
            )
        }
    }

    private suspend fun TestScope.runtime(): OidcRuntime {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = MockEngine(
            MockEngineConfig().apply {
                this.dispatcher = dispatcher
                addHandler { request ->
                    val json = headersOf("Content-Type", "application/json")
                    if (request.url.host in unreached) throw ConnectTimeoutException("no route to the provider", null)
                    if (request.url.encodedPath.endsWith("/.well-known/openid-configuration")) {
                        respond(DISCOVERY.replace("$ISSUER/token", tokenEndpoint), HttpStatusCode.OK, json)
                    } else {
                        val form = request.body.toByteArray().decodeToString()
                        providerAnswers.await()
                        val nonce = browser.opened.lastOrNull()
                            ?.takeIf { "authorization_code" in form }
                            ?.let { Url(it).parameters["nonce"] }
                        val token = idToken("prod-admin", NOW + 600, nonce)
                        val body = """{"id_token":"$token","refresh_token":"new-refresh","token_type":"bearer","expires_in":600}"""
                        respond(body, HttpStatusCode.OK, json)
                    }
                }
            },
        )
        for (login in listOf(prod, staging)) consent.allow(login.identity.id, ServerBinding.of(login.cluster.endpoint))
        return OidcRuntime(
            engines = GatewayEngines(EngineFactory { engine }, plainHttp = null).engines,
            vault = vault,
            identities = FakeIdentityRepository(listOf(prod.identity, staging.identity)),
            consent = consent,
            clusters = FakeClusterRepository(listOf(prod.cluster, staging.cluster)),
            browser = browser,
            checkLocalNetwork = CheckLocalNetwork(localNetwork),
            receivers = RedirectReceiverFactory { BrowserRedirect() },
            appLinks = AppLinkRedirects(RedirectStyle.APP_LINK_URI, OidcRuntime.LONGEST_WAIT),
            clock = object : Clock {
                override fun now(): Instant = Instant.fromEpochSeconds(NOW)
            },
            scope = backgroundScope,
            timeSource = testScheduler.timeSource,
        )
    }

    private inner class BrowserRedirect : RedirectReceiver {
        override val redirectUri: String = "http://localhost:8000"

        override suspend fun awaitCallback(validate: (callbackUri: String) -> CallbackResult): CallbackResult =
            validate("http://localhost:8000?code=the-code&state=${Url(browser.opened.last()).parameters["state"]}")

        override fun close() = Unit
    }

    /** The cluster opens: what a session of it, a glance from Home included, does with its login. */
    private suspend fun OidcRuntime.open(login: Login): CredentialSource =
        assertIs<Outcome.Success<CredentialSource>>(credentials.source(login.identity.id, login.cluster, CredentialFailures())).value

    private fun subjectOf(credentials: Credentials): String {
        val claims = assertIs<Credentials.Bearer>(credentials).token.reveal().split('.')[1]
        return Regex("\"sub\":\"([^\"]+)\"").find(url.decode(claims).decodeToString())!!.groupValues[1]
    }

    @Test
    fun eachClusterKeepsItsLoginWhenTheOtherOneOpens() = runTest {
        prod.loggedIn("prod-admin")
        staging.loggedIn("staging-viewer")
        val oidc = runtime()
        val prodSource = oidc.open(prod)
        val stagingSource = oidc.open(staging)
        assertEquals("prod-admin", subjectOf(prodSource.credentials()))
        assertEquals("staging-viewer", subjectOf(stagingSource.credentials()))
        assertEquals("prod-admin", subjectOf(prodSource.credentials()))
    }

    @Test
    fun aRefreshLandsAtItsOwnLoginWhenTheOtherClusterOpensMeanwhile() = runTest {
        prod.loggedIn("prod-admin", exp = NOW - 60)
        val oidc = runtime()
        val prodSource = oidc.open(prod)
        val request = backgroundScope.async { prodSource.credentials() }
        runCurrent()

        val stagingSource = oidc.open(staging)
        providerAnswers.complete(Unit)
        runCurrent()
        assertEquals("prod-admin", subjectOf(request.await()))
        assertEquals("new-refresh", prod.tokens()?.refreshToken?.reveal())
        assertEquals(null, staging.tokens(), "the other login got nothing")
        assertIs<Credentials.LoginRequired>(stagingSource.credentials(), "and its server is sent nothing")
    }

    @Test
    fun aLoginLandsAtItsOwnIdentityWhenTheOtherClusterOpensWhileTheBrowserIsOpen() = runTest {
        providerAnswers.complete(Unit)
        val oidc = runtime()
        val login = async { oidc.login.login(prod.identity, RedirectStyle.LOOPBACK, PendingLogins.LONGEST) }
        runCurrent()

        val stagingSource = oidc.open(staging)
        browser.comeBack()
        assertEquals(Outcome.Success(Unit), login.await())
        assertEquals("new-refresh", prod.tokens()?.refreshToken?.reveal())
        assertEquals(null, staging.tokens(), "the other login got nothing")
        assertIs<Credentials.LoginRequired>(stagingSource.credentials(), "and its server is sent nothing")
        assertEquals("prod-admin", subjectOf(oidc.open(prod).credentials()))
    }

    private val lan = "sso.home.arpa"

    /** On Android 17 without the permission: [host] is on the local network, and nothing reaches it. */
    private fun blocks(host: String): KubeFailure.LocalNetworkDenied {
        localNetwork.permission = LocalNetworkPermission.DENIED
        localNetwork.localNames += host
        unreached += host
        return KubeFailure.LocalNetworkDenied(ServerOrigin(ServerScheme.HTTPS, host, 443), LocalNetworkPermission.DENIED)
    }

    /** What the screens show for a request of prod's session whose ID token has to be renewed first. */
    private suspend fun OidcRuntime.refreshFailure(): KubeFailure? {
        val failures = CredentialFailures()
        val source = assertIs<Outcome.Success<CredentialSource>>(credentials.source(prod.identity.id, prod.cluster, failures)).value
        assertIs<Credentials.Unavailable>(source.credentials())
        return failures.last
    }

    /** The refresh: the cluster is reached over a VPN, and its provider is on the LAN. */
    @Test
    fun aRefreshAtAProviderOnTheLocalNetworkAsksForThePermission() = runTest {
        prod.loggedIn("prod-admin", exp = NOW - 60)
        val denied = blocks("login.example.com")
        val oidc = runtime()
        assertEquals(denied, oidc.refreshFailure())
        assertEquals(denied, oidc.refreshFailure(), "and while the library shares the failure it had")
    }

    @Test
    fun aRefreshAtATokenEndpointOnTheLocalNetworkAsksForThePermission() = runTest {
        prod.loggedIn("prod-admin", exp = NOW - 60)
        tokenEndpoint = "https://$lan/token"
        val denied = blocks(lan)
        assertEquals(denied, runtime().refreshFailure())
    }

    @Test
    fun aProviderThatIsDownStaysUnreachable() = runTest {
        prod.loggedIn("prod-admin", exp = NOW - 60)
        unreached += "login.example.com"
        localNetwork.permission = LocalNetworkPermission.DENIED
        assertIs<KubeFailure.Unreachable>(runtime().refreshFailure())
    }

    @Test
    fun aLoginWhoseTokenEndpointIsOnTheLocalNetworkAsksForThePermission() = runTest {
        tokenEndpoint = "https://$lan/token"
        val denied = blocks(lan)
        val oidc = runtime()
        suspend fun login(): Outcome<Unit> {
            val login = async { oidc.login.login(prod.identity, RedirectStyle.LOOPBACK, PendingLogins.LONGEST) }
            runCurrent()
            browser.comeBack()
            return login.await()
        }
        assertEquals(Outcome.Failure(denied), login())

        localNetwork.permission = LocalNetworkPermission.GRANTED
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.EXCHANGE_UNREACHABLE)), login())
    }

    /** What the app calls one login is what the library would: else the app would keep two of them, or join two that differ. */
    @Test
    fun theAppAndTheLibraryDrawTheSameLine() {
        val logins = listOf(
            Triple(ISSUER, "kubernetes", listOf("openid", "email")),
            Triple("$ISSUER/", "kubernetes", listOf("email", "openid", "email")),
            Triple("https://LOGIN.example.com:443/realms/ops", "kubernetes", listOf("email")),
            Triple("https://login.example.com:8443/realms/ops", "kubernetes", listOf("openid", "email")),
            Triple("https://login.example.com/realms/Ops", "kubernetes", listOf("openid", "email")),
            Triple("https://login.example.com", "kubernetes", listOf("openid", "email")),
            Triple("https://login.example.com/", "kubernetes", listOf("openid", "email")),
            Triple(ISSUER, "Kubernetes", listOf("openid", "email")),
            Triple(ISSUER, "kubernetes", listOf("openid", "email", "groups")),
        )
        for (a in logins) {
            for (b in logins) {
                val library =
                    LibraryIdentity(a.first, a.second, a.third.toSet()).key == LibraryIdentity(b.first, b.second, b.third.toSet()).key
                val app = LoginSettings.of(a.first, a.second, a.third) == LoginSettings.of(b.first, b.second, b.third)
                assertEquals(library, app, "$a and $b")
            }
        }
    }

    /** A cluster stored before this was refused at the import: it says why it cannot log in, and nothing is sent. */
    @Test
    fun aServerWithoutAVerifiedAndPinnedCaIsRefusedWithItsReason() = runTest {
        val oidc = runtime()
        val skip = prod.cluster.copy(endpoint = prod.cluster.endpoint.copy(tls = TlsMode.InsecureSkipVerify(Instant.fromEpochSeconds(NOW))))
        assertEquals(
            Outcome.Failure(KubeFailure.PolicyViolation(listOf(ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS))),
            oidc.credentials.source(prod.identity.id, skip, CredentialFailures()),
        )
        val unpinned = prod.cluster.copy(endpoint = prod.cluster.endpoint.withPin(null))
        assertEquals(
            Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true)),
            oidc.credentials.source(prod.identity.id, unpinned, CredentialFailures()),
        )
    }

    private companion object {
        val url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val DISCOVERY = """{"issuer":"$ISSUER","authorization_endpoint":"$ISSUER/auth","token_endpoint":"$ISSUER/token",""" +
            """"code_challenge_methods_supported":["S256"]}"""

        /** An unsigned ID token: the library checks claims, the API server checks signatures. */
        fun idToken(subject: String, exp: Long, nonce: String? = null): String {
            val header = url.encode("""{"alg":"RS256"}""".encodeToByteArray())
            val named = nonce?.let { ""","nonce":"$it"""" }.orEmpty()
            val claims = """{"iss":"$ISSUER","sub":"$subject","aud":"kubernetes","exp":$exp,"iat":${NOW - 1}$named}"""
            return "$header.${url.encode(claims.encodeToByteArray())}.c2ln"
        }
    }
}
