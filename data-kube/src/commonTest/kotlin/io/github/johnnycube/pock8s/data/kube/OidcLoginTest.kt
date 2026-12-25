package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.http.RedirectPortUnavailableException
import io.github.johnnycube.kubekmp.auth.http.RedirectReceiver
import io.github.johnnycube.kubekmp.auth.http.RedirectReceiverFactory
import io.github.johnnycube.kubekmp.auth.http.RedirectTimeoutException
import io.github.johnnycube.kubekmp.auth.oidc.CallbackResult
import io.github.johnnycube.kubekmp.transport.EngineFactory
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val ISSUER = "https://login.example.com/realms/ops"
private const val NOW = 1_800_000_000L

/**
 * The OIDC login through the gateway, against a provider on MockEngine and a browser that takes the user out of the app,
 * as Custom Tabs does on a phone. The provider is unreachable while the user is away: Android blocks the network of an
 * app behind the browser a few seconds after it left, except loopback, so the redirect arrives and the exchange cannot.
 */
class OidcLoginTest {
    private val identity = OidcIdentity(IdentityId("i-1"), ISSUER, "kubernetes", listOf("openid", "email"))
    private val vault = FakeCredentialVault()
    private val browser = FakeLoginBrowser(leavesApp = true)

    /** Whether the user was in the app at each token request. */
    private val exchanges = mutableListOf<Boolean>()

    /** What the token endpoint answers while the network is open. */
    private var tokenAnswer: (nonce: String) -> Pair<Int, String> = { nonce -> 200 to tokens(nonce) }

    private var discoveryDown = false

    /** What the browser hands back for the authorization URL it was given. */
    private var redirect: (authorization: Url) -> String = { url ->
        "http://localhost:8000?code=the-code&state=${url.parameters["state"]}"
    }

    /** The loopback receivers the gateway opened. The app link never opens one. */
    private var loopbackOpened = 0

    private fun TestScope.login(
        receivers: RedirectReceiverFactory = RedirectReceiverFactory { BrowserRedirect().also { loopbackOpened++ } },
        redirect: RedirectStyle = RedirectStyle.LOOPBACK,
        gateway: KubeGateway = gateway(receivers),
        identity: OidcIdentity = this@OidcLoginTest.identity,
        limit: Duration = PendingLogins.LONGEST,
    ) = async { gateway.oidcLogin.login(identity, redirect, limit) }

    private fun TestScope.gateway(receivers: RedirectReceiverFactory): KubeGateway {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = MockEngine(
            MockEngineConfig().apply {
                this.dispatcher = dispatcher
                addHandler { request ->
                    val json = headersOf("Content-Type", "application/json")
                    when (request.url.encodedPath) {
                        "/realms/ops/.well-known/openid-configuration" -> {
                            if (discoveryDown) throw ConnectTimeoutException("no route to the provider", null)
                            respond(DISCOVERY, HttpStatusCode.OK, json)
                        }
                        "/realms/ops/token" -> {
                            exchanges += browser.inApp.value
                            if (!browser.inApp.value) throw ConnectTimeoutException("blocked while in the background", null)
                            val (status, body) = tokenAnswer(Url(browser.opened.last()).parameters["nonce"].orEmpty())
                            respond(body, HttpStatusCode.fromValue(status), json)
                        }
                        else -> error("unexpected ${request.url.encodedPath}")
                    }
                }
            },
        )
        return KubeGateway(
            engines = GatewayEngines(EngineFactory { engine }, plainHttp = null),
            ports = GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), browser),
            identities = ClientIdentitySource.None,
            receivers = receivers,
            clock = object : Clock {
                override fun now(): Instant = Instant.fromEpochSeconds(NOW)
            },
            context = dispatcher,
            channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
            masking = KubeFixtures.editMasking(),
            timeSource = testScheduler.timeSource,
        )
    }

    /** The browser handing the login back over loopback, which stays open while the app is in the background. */
    private inner class BrowserRedirect(private val after: Duration = Duration.ZERO) : RedirectReceiver {
        override val redirectUri: String = "http://localhost:8000"

        override suspend fun awaitCallback(validate: (callbackUri: String) -> CallbackResult): CallbackResult {
            delay(after)
            return validate(redirect(Url(browser.opened.last())))
        }

        override fun close() = Unit
    }

    private fun storedTokens(): VaultSecret.OidcTokens? = vault.entries[VaultTokenStore.ref(identity.id)] as? VaultSecret.OidcTokens

    @Test
    fun aLoginTheUserTookTimeOverFinishesOnceTheUserIsBack() = runTest {
        val login = login()
        runCurrent()
        // The redirect is in. The user is still in the browser, so nothing was sent to the provider's token endpoint.
        assertTrue(login.isActive, "The login must wait for the user, not fail")
        assertEquals(emptyList(), exchanges)

        browser.comeBack()
        assertEquals(Outcome.Success(Unit), login.await())
        assertEquals(listOf(true), exchanges)
        assertEquals("alice@example.com", storedTokens()?.account)
    }

    @Test
    fun aLoginCancelledWhileTheUserIsAwayExchangesNothing() = runTest {
        val login = login()
        runCurrent()
        login.cancel()
        runCurrent()
        browser.comeBack()
        runCurrent()
        assertTrue(login.isCancelled)
        assertEquals(emptyList(), exchanges, "the code never reaches the provider after a cancel")
        assertEquals(null, storedTokens())
    }

    @Test
    fun theCodeIsExchangedOnlyOnceTheVaultIsUnlockedAgain() = runTest {
        val login = login()
        runCurrent()
        vault.lock()
        browser.comeBack()
        runCurrent()
        assertTrue(login.isActive)
        assertEquals(emptyList(), exchanges)

        vault.unlock()
        assertEquals(Outcome.Success(Unit), login.await())
        assertEquals(listOf(true), exchanges)
    }

    /**
     * While a lock waits for a refresh in flight the vault is still unlocked, but the lock has begun, and a code
     * exchanged then would land in a vault about to lock. It waits for the unlock as it would behind a locked vault.
     */
    @Test
    fun aLockThatHasBegunHoldsTheCodeUntilTheUnlock() = runTest {
        val gateway = gateway(RedirectReceiverFactory { BrowserRedirect() })
        val login = login(gateway = gateway)
        runCurrent()
        gateway.tokenRefreshes.stop()
        browser.comeBack()
        runCurrent()
        assertTrue(login.isActive)
        assertEquals(emptyList(), exchanges)

        gateway.tokenRefreshes.resume()
        assertEquals(Outcome.Success(Unit), login.await())
        assertEquals(listOf(true), exchanges)
    }

    @Test
    fun aUserWhoIsNotBackInTimeEndsTheLoginWithoutAnExchange() = runTest {
        val login = login()
        advanceTimeBy(5.minutes + 1.seconds)
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.NOT_RETURNED, limit = 5.minutes)), login.await())
        assertEquals(emptyList(), exchanges)
        assertEquals(null, storedTokens())
    }

    /** Each wait of a login ends at the limit it was given, whichever comes: no redirect, no app link, no user. */
    @Test
    fun aLoginEndsAtItsOwnLimitAndSaysSoInMinutes() = runTest {
        val never = RedirectReceiverFactory { BrowserRedirect(after = Duration.INFINITE) }
        for (limit in listOf(5.minutes, 8.minutes)) {
            val waits = mapOf(
                LoginStage.NO_REDIRECT to login(receivers = never, limit = limit),
                LoginStage.NO_APP_LINK to login(redirect = RedirectStyle.APP_LINK, limit = limit),
                LoginStage.NOT_RETURNED to login(limit = limit),
            )
            advanceTimeBy(limit - 1.seconds)
            runCurrent()
            for ((stage, login) in waits) assertTrue(login.isActive, "$stage, $limit")
            advanceTimeBy(2.seconds)
            for ((stage, login) in waits) assertEquals(Outcome.Failure(KubeFailure.LoginFailed(stage, limit = limit)), login.await())
        }
        assertEquals(emptyList(), exchanges)
    }

    /** The limit is one for the whole login: what the redirect took, the return no longer has. */
    @Test
    fun theWaitForTheReturnHasOnlyWhatTheRedirectLeft() = runTest {
        val login = login(receivers = { BrowserRedirect(after = 7.minutes) }, limit = 8.minutes)
        advanceTimeBy(8.minutes - 1.seconds)
        runCurrent()
        assertTrue(login.isActive)
        advanceTimeBy(2.seconds)
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.NOT_RETURNED, limit = 8.minutes)), login.await())
    }

    @Test
    fun aVaultThatStaysLockedEndsTheLoginAsInterruptedByTheLock() = runTest {
        val login = login()
        runCurrent()
        vault.lock()
        browser.comeBack()
        advanceTimeBy(5.minutes + 1.seconds)
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), login.await())
        assertEquals(emptyList(), exchanges)
    }

    @Test
    fun aCodeTheProviderRefusesNamesTheExchange() = runTest {
        tokenAnswer = { 400 to """{"error":"invalid_grant","error_description":"Code not valid"}""" }
        val login = login()
        runCurrent()
        browser.comeBack()
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.EXCHANGE_REFUSED, "invalid_grant")), login.await())
        assertEquals(null, storedTokens())
    }

    @Test
    fun aLoginWhoseClientSecretIsMissingIsRefusedBeforeTheBrowserOpens() = runTest {
        val login = login(identity = identity.copy(hasClientSecret = true))
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.NO_CLIENT_SECRET)), login.await())
        assertEquals(emptyList(), browser.opened)
    }

    @Test
    fun aRedirectForAnotherLoginIsRefusedBeforeTheUserIsWaitedFor() = runTest {
        redirect = { "http://localhost:8000?code=the-code&state=forged" }
        val login = login()
        runCurrent()
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.REDIRECT_REJECTED)), login.await())
        assertEquals(emptyList(), exchanges)
    }

    @Test
    fun anIdTokenOfAnotherLoginIsNotStored() = runTest {
        tokenAnswer = { 200 to tokens(nonce = "replayed") }
        val login = login()
        runCurrent()
        browser.comeBack()
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.TOKENS_REJECTED)), login.await())
        assertEquals(null, storedTokens())
    }

    @Test
    fun theListenerAndTheRedirectWaitAreNamed() = runTest {
        val busy = login(receivers = { throw RedirectPortUnavailableException(listOf(8000, 18000)) })
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.LISTENER)), busy.await())
        val late = login(receivers = { throw RedirectTimeoutException(5.minutes) })
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.NO_REDIRECT, limit = 5.minutes)), late.await())
        assertEquals(
            KubeFailure.LoginFailed(LoginStage.NO_APP_LINK, limit = 8.minutes),
            OidcRuntime.loginFailure(RedirectTimeoutException(8.minutes), RedirectStyle.APP_LINK, limit = 8.minutes),
        )
    }

    @Test
    fun anUnreachableProviderIsNamedWithTheStepThatNeededIt() = runTest {
        discoveryDown = true
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.PROVIDER)), login().await())
        assertEquals(emptyList(), browser.opened)

        discoveryDown = false
        tokenAnswer = { throw ConnectTimeoutException("no route to the provider", null) }
        val login = login()
        runCurrent()
        browser.comeBack()
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.EXCHANGE_UNREACHABLE)), login.await())
    }

    @Test
    fun theAppLinkSendsItsOwnRedirectAndCompletesTheLoginItWasHandedBack() = runTest {
        val gateway = gateway(RedirectReceiverFactory { BrowserRedirect().also { loopbackOpened++ } })
        val login = login(redirect = RedirectStyle.APP_LINK, gateway = gateway)
        runCurrent()
        val authorization = Url(browser.opened.single())
        assertEquals(RedirectStyle.APP_LINK_URI, authorization.parameters["redirect_uri"])
        assertEquals(0, loopbackOpened, "no loopback port is opened for an app link login")

        // Android opens the app through the link: the user is back, and the activity hands the URL in.
        browser.comeBack()
        assertTrue(gateway.receiveLoginRedirect(appLink("the-code", authorization.parameters["state"])))
        assertEquals(Outcome.Success(Unit), login.await())
        assertEquals(listOf(true), exchanges)
        assertEquals("alice@example.com", storedTokens()?.account)
        assertFalse(gateway.receiveLoginRedirect(appLink("the-code", authorization.parameters["state"])), "a replay finds no login")
    }

    @Test
    fun aForgedAppLinkLogsNobodyIn() = runTest {
        val gateway = gateway(RedirectReceiverFactory { BrowserRedirect() })
        // Without a waiting login a callback is dropped, whatever it says.
        assertFalse(gateway.receiveLoginRedirect(appLink("attacker-code", "anything")))

        val login = login(redirect = RedirectStyle.APP_LINK, gateway = gateway)
        runCurrent()
        browser.comeBack()
        val state = Url(browser.opened.single()).parameters["state"]
        // Another app sends the link with a state of its own, or the right state at another address.
        // False with a login waiting: the link activity must not bring the app forward over the user's browser tab.
        assertFalse(gateway.receiveLoginRedirect(appLink("attacker-code", "forged")))
        assertFalse(gateway.receiveLoginRedirect(appLink("attacker-code", null)))
        // Malformed, or the right state twice: proves nothing, ends nothing.
        val link = RedirectStyle.APP_LINK_URI
        for (query in listOf("a=1&a=2", "x=%ZZ", "code=attacker-code&state=$state&state=$state")) {
            assertFalse(gateway.receiveLoginRedirect("$link?$query"), query)
        }
        assertFalse(gateway.receiveLoginRedirect("https://evil.example/oidc/callback?code=attacker-code&state=$state"))
        assertFalse(gateway.receiveLoginRedirect("https://pock8s.johanneskueber.com/other?code=attacker-code&state=$state"))
        assertFalse(gateway.receiveLoginRedirect("http://pock8s.johanneskueber.com/oidc/callback?code=attacker-code&state=$state"))
        assertFalse(gateway.receiveLoginRedirect("not a url"))
        runCurrent()
        assertTrue(login.isActive, "a forged callback neither completes nor ends the login")
        assertEquals(emptyList(), exchanges)

        advanceTimeBy(5.minutes + 1.seconds)
        assertEquals(Outcome.Failure(KubeFailure.LoginFailed(LoginStage.NO_APP_LINK, limit = 5.minutes)), login.await())
        assertEquals(emptyList(), exchanges, "no forged code ever reached the provider")
        assertEquals(null, storedTokens())
    }

    @Test
    fun aLoopbackLoginTakesNoAppLink() = runTest {
        redirect = { url -> "http://localhost:8000?code=the-code&state=${url.parameters["state"]}" }
        val gateway = gateway(RedirectReceiverFactory { BrowserRedirect() })
        val login = login(gateway = gateway)
        runCurrent()
        assertEquals("http://localhost:8000", Url(browser.opened.single()).parameters["redirect_uri"])
        assertFalse(gateway.receiveLoginRedirect(appLink("the-code", Url(browser.opened.single()).parameters["state"])))
        browser.comeBack()
        assertEquals(Outcome.Success(Unit), login.await())
    }

    private fun appLink(code: String, state: String?): String =
        "${RedirectStyle.APP_LINK_URI}?code=$code" + (state?.let { "&state=$it" } ?: "")

    private companion object {
        val DISCOVERY = """{"issuer":"$ISSUER","authorization_endpoint":"$ISSUER/auth","token_endpoint":"$ISSUER/token",""" +
            """"code_challenge_methods_supported":["S256"]}"""

        /** An unsigned ID token: the login checks claims, the API server checks signatures. */
        fun tokens(nonce: String): String {
            val url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            val header = url.encode("""{"alg":"RS256"}""".encodeToByteArray())
            val claims = """{"iss":"$ISSUER","sub":"alice","aud":"kubernetes","exp":${NOW + 600},"iat":$NOW,""" +
                """"nonce":"$nonce","email":"alice@example.com"}"""
            val idToken = "$header.${url.encode(claims.encodeToByteArray())}.c2ln"
            return """{"id_token":"$idToken","refresh_token":"refresh-1","access_token":"access-1","token_type":"bearer",""" +
                """"expires_in":600}"""
        }
    }
}
