package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.http.AppLinkRedirects
import io.github.johnnycube.kubekmp.auth.http.RedirectReceiverFactory
import io.github.johnnycube.kubekmp.transport.CredentialSource
import io.github.johnnycube.kubekmp.transport.Credentials
import io.github.johnnycube.kubekmp.transport.EngineFactory
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val ISSUER = "https://login.example.com/realms/ops"
private const val NOW = 1_800_000_000L

/**
 * Backlog M2-8: the app lock and an OIDC refresh in flight, through the gateway's OIDC runtime and the library's session
 * registry, against a provider on MockEngine that rotates the refresh token on every refresh. Virtual time throughout.
 */
class LockDuringRefreshTest {
    private val identity = OidcIdentity(IdentityId("i-1"), ISSUER, "kubernetes", listOf("openid", "email"))

    /** Another login at the same provider (other scopes, so another session of the library). */
    private val other = OidcIdentity(IdentityId("i-2"), ISSUER, "kubernetes", listOf("openid"))
    private val identities = FakeIdentityRepository(listOf(identity, other))
    private val vault = FakeCredentialVault()
    private val consent = FakeIdentityConsentStore()
    private val cluster: ClusterConfig = Fixtures.cluster(
        endpoint = Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, pin = CaFingerprint("ab".repeat(32)))),
        auth = AuthRef.Oidc(identity.id),
    )

    /** The refresh tokens the provider received, in order. */
    private val refreshesSent = mutableListOf<String>()

    /** The provider answers a refresh once this completes. */
    private val providerAnswers = CompletableDeferred<Unit>()

    /** What the provider answers to a refresh token: it rotates unless a test says otherwise. */
    private var answer: (sent: String) -> Pair<Int, String> = { sent -> 200 to rotated(sent) }

    private suspend fun TestScope.runtime(allowed: IdentityConsentStore = consent): OidcRuntime {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = MockEngine(
            MockEngineConfig().apply {
                this.dispatcher = dispatcher
                addHandler { request ->
                    val json = headersOf("Content-Type", "application/json")
                    when (request.url.encodedPath) {
                        "/realms/ops/.well-known/openid-configuration" -> respond(DISCOVERY, HttpStatusCode.OK, json)
                        "/realms/ops/token" -> {
                            val form = request.body.toByteArray().decodeToString()
                            val sent = Regex("refresh_token=([^&]+)").find(form)?.groupValues?.get(1) ?: error("not a refresh: $form")
                            refreshesSent += sent
                            providerAnswers.await()
                            val (status, body) = answer(sent)
                            respond(body, HttpStatusCode.fromValue(status), json)
                        }
                        else -> error("unexpected ${request.url.encodedPath}")
                    }
                }
            },
        )
        for (login in listOf(identity, other)) {
            consent.allow(login.id, ServerBinding.of(cluster.endpoint))
            vault.entries[VaultTokenStore.ref(login.id)] = VaultSecret.OidcTokens(
                refreshToken = SecretValue("refresh-1"),
                idToken = SecretValue(idToken(exp = NOW - 60)),
                expiresAt = Instant.fromEpochSeconds(NOW - 60),
                obtainedAt = Instant.fromEpochSeconds(NOW - 3_600),
            )
        }
        return OidcRuntime(
            engines = GatewayEngines(EngineFactory { engine }, plainHttp = null).engines,
            vault = vault,
            identities = identities,
            consent = allowed,
            clusters = FakeClusterRepository(),
            browser = FakeLoginBrowser(),
            checkLocalNetwork = CheckLocalNetwork(FakeLocalNetworkAccess()),
            receivers = RedirectReceiverFactory { error("no interactive login in this test") },
            appLinks = AppLinkRedirects(RedirectStyle.APP_LINK_URI, OidcRuntime.LOGIN_TIMEOUT),
            clock = object : Clock {
                override fun now(): Instant = Instant.fromEpochSeconds(NOW)
            },
            scope = backgroundScope,
            timeSource = testScheduler.timeSource,
        )
    }

    private suspend fun OidcRuntime.source(login: OidcIdentity, failures: CredentialFailures = CredentialFailures()): CredentialSource {
        val source = credentials.source(login.id, cluster.copy(auth = AuthRef.Oidc(login.id)), failures)
        return assertIs<Outcome.Success<CredentialSource>>(source).value
    }

    /** A request of a cluster that needs a token now: the stored one expired, so the library refreshes. */
    private fun TestScope.request(source: CredentialSource): Deferred<Credentials> = backgroundScope.async { source.credentials() }

    private fun lockApp(oidc: OidcRuntime): LockApp =
        LockApp(FakeClusterSessions(), FakeConnectionPool(), vault, idlePortForwards(), TestWriteAuthority().window, oidc.refreshes)

    private fun stored(login: OidcIdentity = identity): String? =
        (vault.entries[VaultTokenStore.ref(login.id)] as? VaultSecret.OidcTokens)?.refreshToken?.reveal()

    /** The acceptance test of M2-8: the provider rotated the token while the app locked, and the new one is kept. */
    @Test
    fun aRefreshThatRotatesItsTokenDuringTheLockSavesTheNewToken() = runTest {
        val oidc = runtime()
        val request = request(oidc.source(identity))
        runCurrent()
        assertEquals(listOf("refresh-1"), refreshesSent, "the refresh token is spent at the provider")

        val lock = launch { lockApp(oidc)() }
        runCurrent()
        assertEquals(VaultState.Unlocked, vault.state.value, "the vault waits for the refresh in flight")

        advanceTimeBy(1.seconds)
        providerAnswers.complete(Unit)
        runCurrent()
        assertTrue(lock.isCompleted, "the lock goes on as soon as the refresh stored its token")
        assertEquals(1_000, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals("refresh-2", stored(), "the rotated refresh token is in the vault")
        assertIs<Credentials.Bearer>(request.await())
    }

    /** A provider that never answers holds the vault open for the bound, not for the library's 30 s call timeout. */
    @Test
    fun aRefreshThatHangsIsAbandonedAtTheBoundAndTheVaultLocks() = runTest {
        val oidc = runtime()
        request(oidc.source(identity))
        runCurrent()

        val lock = launch { lockApp(oidc)() }
        advanceTimeBy(LockApp.REFRESH_WAIT - 1.milliseconds)
        runCurrent()
        assertEquals(VaultState.Unlocked, vault.state.value)
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertTrue(lock.isCompleted)
        assertEquals(LockApp.REFRESH_WAIT.inWholeMilliseconds, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)

        // The provider answers after the lock: the rotated token cannot be stored, as before M2-8.
        providerAnswers.complete(Unit)
        runCurrent()
        assertEquals("refresh-1", stored())

        // The library keeps it in memory: while the process lives, the first request after the unlock stores it.
        vault.unlock()
        oidc.refreshes.resume()
        assertIs<Credentials.Bearer>(oidc.source(identity).credentials())
        assertEquals("refresh-2", stored())
        assertEquals(listOf("refresh-1"), refreshesSent)
    }

    /**
     * While the lock waits for one refresh the vault is still unlocked, yet no other refresh starts and no stored token is
     * read: the request fails as a locked vault does and the provider sees nothing of it.
     */
    @Test
    fun noRefreshStartsAfterTheLockBegan() = runTest {
        val oidc = runtime()
        request(oidc.source(identity))
        runCurrent()
        val lock = launch { lockApp(oidc)() }
        runCurrent()
        assertEquals(VaultState.Unlocked, vault.state.value)

        val failures = CredentialFailures()
        val late = request(oidc.source(other, failures))
        runCurrent()
        assertIs<Credentials.Unavailable>(late.await())
        assertEquals(KubeFailure.VaultLocked, failures.last)
        assertEquals(listOf("refresh-1"), refreshesSent, "only the refresh from before the lock reached the provider")

        providerAnswers.complete(Unit)
        runCurrent()
        assertTrue(lock.isCompleted)
        assertEquals("refresh-1", stored(other), "the other login's token was neither spent nor changed")
    }

    /** A provider that ends the session during the lock: the library clears it, and the wait ends with the clear. */
    @Test
    fun aRefreshTheProviderRejectsDuringTheLockEndsTheWaitWithTheClear() = runTest {
        answer = { 400 to """{"error":"invalid_grant","error_description":"Token is not active"}""" }
        val oidc = runtime()
        val request = request(oidc.source(identity))
        runCurrent()
        val lock = launch { lockApp(oidc)() }
        advanceTimeBy(1.seconds)
        providerAnswers.complete(Unit)
        runCurrent()
        assertTrue(lock.isCompleted, "the clear settles the refresh")
        assertEquals(1_000, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(null, vault.entries[VaultTokenStore.ref(identity.id)])
        assertIs<Credentials.LoginRequired>(request.await())
    }

    /**
     * Which of the library's "unavailable" answers a watch tries again (review DW-1). Told apart by the library's codes, so
     * the real source is asked: a provider that is down is a connection to wait for, a server or a store it refuses is not.
     */
    @Test
    fun onlyALoginThatCannotBeRenewedNowCountsAsUnreachable() = runTest {
        answer = { 503 to "" }
        providerAnswers.complete(Unit)
        var broken = false
        val oidc = runtime(
            object : IdentityConsentStore by consent {
                override suspend fun allowed(identity: IdentityId): Set<ServerBinding> =
                    if (broken) error("disk I/O error") else consent.allowed(identity)
            },
        )
        val failures = CredentialFailures()
        assertIs<Credentials.Unavailable>(oidc.source(identity, failures).credentials())
        assertEquals(KubeFailures.LOGIN_NOT_RENEWED, failures.last)
        // Within the library's cooldown nothing is sent, and the answer is the same.
        assertIs<Credentials.Unavailable>(oidc.source(identity, failures).credentials())
        assertEquals(KubeFailures.LOGIN_NOT_RENEWED, failures.last)
        assertEquals(1, refreshesSent.size)

        broken = true
        assertIs<Credentials.Unavailable>(oidc.source(identity, failures).credentials())
        assertEquals(KubeFailure.Unexpected("The login could not be read"), failures.last)
    }

    /** Two requests of one login: the library sends one refresh, and the lock's wait ends with its save. */
    @Test
    fun twoRequestsOfOneLoginDuringTheLockSendOneRefresh() = runTest {
        val oidc = runtime()
        val first = request(oidc.source(identity))
        val second = request(oidc.source(identity))
        runCurrent()
        assertEquals(listOf("refresh-1"), refreshesSent)
        val lock = launch { lockApp(oidc)() }
        val third = request(oidc.source(identity))
        advanceTimeBy(1.seconds)
        providerAnswers.complete(Unit)
        runCurrent()
        assertTrue(lock.isCompleted)
        assertEquals(1_000, currentTime)
        assertEquals("refresh-2", stored())
        assertEquals(listOf("refresh-1"), refreshesSent, "single flight, and none after the lock began")
        assertIs<Credentials.Bearer>(first.await())
        // The others waited behind the refresh and then met the lock: no token is read once it began.
        assertIs<Credentials.Unavailable>(second.await())
        assertIs<Credentials.Unavailable>(third.await())
    }

    /**
     * The lock of a screen that went off does not wait. The token the provider rotated meanwhile cannot go into the locked
     * vault; the library keeps it in memory and stores it at the first request after the unlock.
     */
    @Test
    fun aScreenOffLockDoesNotWaitAndTheTokenIsStoredAfterTheUnlock() = runTest {
        val oidc = runtime()
        request(oidc.source(identity))
        runCurrent()
        lockApp(oidc)(waitForRefreshes = false)
        assertEquals(0, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)

        advanceTimeBy(1.seconds)
        providerAnswers.complete(Unit)
        runCurrent()
        assertEquals("refresh-1", stored())

        vault.unlock()
        oidc.refreshes.resume()
        assertIs<Credentials.Bearer>(oidc.source(identity).credentials())
        assertEquals("refresh-2", stored())
        assertEquals(listOf("refresh-1"), refreshesSent)
    }

    /** The sweep after the unlock, while a refresh waits for its answer: the spent token and then the new one stay. */
    @Test
    fun theSweepAfterAnUnlockLeavesARefreshInFlightAlone() = runTest {
        val left = VaultTokenStore.ref(IdentityId("left-behind"))
        vault.entries[left] = VaultSecret.OidcTokens(SecretValue("orphan"), idToken = null)
        val oidc = runtime()
        val request = request(oidc.source(identity))
        runCurrent()
        assertEquals(listOf("refresh-1"), refreshesSent)
        val store = ClusterStore(FakeClusterRepository(listOf(cluster)), identities, consent, vault)
        store.removeLeftBehind()
        assertEquals("refresh-1", stored())
        assertEquals(null, vault.entries[left])

        providerAnswers.complete(Unit)
        runCurrent()
        assertIs<Credentials.Bearer>(request.await())
        store.removeLeftBehind()
        assertEquals("refresh-2", stored())
    }

    /** The same for an identity no cluster names any more: the refresh ends, and its tokens go with the next sweep. */
    @Test
    fun aRefreshOfAnIdentityTheSweepTookEndsAndItsTokensGoWithTheNextSweep() = runTest {
        val oidc = runtime()
        val request = request(oidc.source(identity))
        runCurrent()
        val store = ClusterStore(FakeClusterRepository(), identities, consent, vault)
        store.removeLeftBehind()
        assertEquals(null, stored())

        providerAnswers.complete(Unit)
        runCurrent()
        request.await()
        assertEquals("refresh-2", stored())
        store.removeLeftBehind()
        assertEquals(null, stored())
    }

    private companion object {
        val DISCOVERY = """{"issuer":"$ISSUER","authorization_endpoint":"$ISSUER/auth","token_endpoint":"$ISSUER/token",""" +
            """"code_challenge_methods_supported":["S256"]}"""

        /** An unsigned ID token: the library checks claims, the API server checks signatures. */
        fun idToken(exp: Long): String {
            val url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            val header = url.encode("""{"alg":"RS256"}""".encodeToByteArray())
            val claims = """{"iss":"$ISSUER","sub":"alice","aud":"kubernetes","exp":$exp,"iat":${exp - 600}}"""
            return "$header.${url.encode(claims.encodeToByteArray())}.c2ln"
        }

        /** The provider rotates: `refresh-1` comes back as `refresh-2`. */
        fun rotated(sent: String): String {
            val next = "refresh-" + (sent.removePrefix("refresh-").toInt() + 1)
            return """{"id_token":"${idToken(NOW + 600)}","refresh_token":"$next","token_type":"bearer","expires_in":600}"""
        }
    }
}
