package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.oidc.ServerAllowList
import io.github.johnnycube.kubekmp.auth.oidc.TokenSet
import io.github.johnnycube.kubekmp.core.CredentialProblem
import io.github.johnnycube.kubekmp.core.Secret
import io.github.johnnycube.kubekmp.transport.CredentialSource
import io.github.johnnycube.kubekmp.transport.Credentials
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import io.github.johnnycube.kubekmp.core.ServerOrigin as LibraryOrigin

class OidcAdaptersTest {
    private val login = OidcIdentity(IdentityId("i-1"), "https://login.example.com/realms/ops", "kubernetes", listOf("openid", "email"))
    private val pin = CaFingerprint("ab".repeat(32))
    private val origin = ServerOrigin(ServerScheme.HTTPS, "lab.example.com", 6443)

    private fun jwt(exp: Long): String {
        val url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val header = url.encode("""{"alg":"RS256"}""".encodeToByteArray())
        val payload = url.encode("""{"iss":"https://login.example.com/realms/ops","sub":"alice","exp":$exp}""".encodeToByteArray())
        return "$header.$payload.c2ln"
    }

    @Test
    fun importedTokensAreAnIdentityOfTheirOwn() {
        val keys = IdentityKeys()
        val fromLogin = keys.register(login)
        val imported = keys.register(login.copy(id = IdentityId("i-2"), origin = IdentityOrigin.IMPORTED_TOKENS))
        assertNotEquals(fromLogin.key, imported.key)
        assertTrue(imported.isImported)
        assertEquals(IdentityId("i-1"), keys.idOf(fromLogin.key))
        assertEquals(IdentityId("i-2"), keys.idOf(imported.key))
        // Short and long ids both give a session id the library accepts.
        assertEquals(16, IdentityKeys.sessionId(IdentityId("a")).length)
        assertTrue(IdentityKeys.sessionId(IdentityId("x".repeat(300))).length <= 128)
    }

    @Test
    fun theTokenStorePersistsEveryFieldOfATokenSet() = runTest {
        val vault = FakeCredentialVault()
        val keys = IdentityKeys()
        val key = keys.register(login).key
        val store = VaultTokenStore(vault, keys, SessionStates(), RefreshGate())
        val tokens = TokenSet(
            idToken = Secret("id"),
            refreshToken = Secret("refresh"),
            expiresAtEpochSeconds = 1_796_000_000,
            obtainedAtEpochSeconds = 1_795_990_000,
            accessToken = Secret("access"),
            needsReauthentication = true,
        )
        store.save(key, tokens)
        val stored = vault.entries.getValue(VaultTokenStore.ref(login.id)) as VaultSecret.OidcTokens
        assertEquals(Instant.fromEpochSeconds(1_796_000_000), stored.expiresAt)
        assertEquals(SecretValue("access"), stored.accessToken)
        val loaded = store.load(key)!!
        assertEquals(tokens.expiresAtEpochSeconds, loaded.expiresAtEpochSeconds)
        assertEquals(tokens.obtainedAtEpochSeconds, loaded.obtainedAtEpochSeconds)
        assertEquals("refresh", loaded.refreshToken?.reveal())
        assertEquals("access", loaded.accessToken?.reveal())
        assertTrue(loaded.needsReauthentication)
        store.clear(key)
        assertNull(store.load(key))
    }

    @Test
    fun theAccountOfALoginIsStoredAndOutlivesARefresh() = runTest {
        val vault = FakeCredentialVault()
        val keys = IdentityKeys()
        val key = keys.register(login).key
        val store = VaultTokenStore(vault, keys, SessionStates(), RefreshGate())
        val tokens = TokenSet(
            Secret("id"),
            Secret("refresh"),
            expiresAtEpochSeconds = 1_796_000_000,
            obtainedAtEpochSeconds = 1_795_990_000,
        )
        store.save(key, tokens)
        store.rememberAccount(login.id, "ada@example.com")
        val refreshed = TokenSet(
            Secret("id-2"),
            tokens.refreshToken,
            expiresAtEpochSeconds = 1_796_003_600,
            obtainedAtEpochSeconds = tokens.obtainedAtEpochSeconds,
            accessToken = tokens.accessToken,
            needsReauthentication = tokens.needsReauthentication,
        )
        store.save(key, refreshed)
        val stored = vault.entries.getValue(VaultTokenStore.ref(login.id)) as VaultSecret.OidcTokens
        assertEquals("ada@example.com", stored.account)
        assertEquals(SecretValue("id-2"), stored.idToken)
        assertEquals(IdentitySession.Active(Instant.fromEpochSeconds(1_796_003_600), "ada@example.com"), VaultTokenStore.session(stored))
    }

    @Test
    fun noAccountIsRememberedWithoutTokens() = runTest {
        val vault = FakeCredentialVault()
        val keys = IdentityKeys()
        keys.register(login)
        VaultTokenStore(vault, keys, SessionStates(), RefreshGate()).rememberAccount(login.id, "ada@example.com")
        assertTrue(vault.entries.isEmpty())
    }

    @Test
    fun aStoredEntryStandsForItsSession() {
        val refresh = SecretValue("refresh")
        assertEquals(IdentitySession.LoggedOut, VaultTokenStore.session(VaultSecret.OidcTokens(null, null)))
        assertEquals(
            IdentitySession.LoginRequired,
            VaultTokenStore.session(VaultSecret.OidcTokens(refresh, null, needsReauthentication = true, account = "ada")),
        )
        assertEquals(IdentitySession.Active(null, null), VaultTokenStore.session(VaultSecret.OidcTokens(refresh, null)))
    }

    @Test
    fun importedTokensTakeTheirExpiryFromTheIdToken() {
        val tokens = VaultTokenStore.tokenSet(VaultSecret.OidcTokens(SecretValue("refresh"), SecretValue(jwt(1_796_000_000))))
        assertEquals(1_796_000_000, tokens.expiresAtEpochSeconds)
        assertEquals(0, tokens.obtainedAtEpochSeconds)
    }

    @Test
    fun aLockedVaultIsReportedAsSuch() = runTest {
        val vault = FakeCredentialVault(unlocked = false)
        val keys = IdentityKeys()
        val key = keys.register(login).key
        val failure = assertFailsWith<KubeFailureException> { VaultTokenStore(vault, keys, SessionStates(), RefreshGate()).load(key) }
        assertEquals(KubeFailure.VaultLocked, failure.failure)
    }

    @Test
    fun theAllowListIsTheConsentStore() = runTest {
        val consent = FakeIdentityConsentStore()
        val keys = IdentityKeys()
        val key = keys.register(login).key
        val lists = ConsentAllowLists(consent, keys)
        consent.allow(login.id, ServerBinding(origin, null))
        val loaded = lists.load(key)
        assertEquals(listOf("https://lab.example.com:6443"), loaded.servers.map { it.endpoint })
        // The library pins the CA on first use and removes servers; both reach the domain's store.
        val other = LibraryOrigin.of("https", "other.example.com", 443, null)
        lists.save(ServerAllowList(key, listOf(ConsentAllowLists.libraryOrigin(origin, pin), other)))
        assertEquals(
            setOf(ServerBinding(origin, pin), ServerBinding(ServerOrigin(ServerScheme.HTTPS, "other.example.com", 443))),
            consent.allowed(login.id),
        )
        lists.save(ServerAllowList(key, listOf(other)))
        assertEquals(setOf(ServerOrigin(ServerScheme.HTTPS, "other.example.com", 443)), consent.origins(login.id))
        assertEquals(emptyList(), lists.load("unknown").servers)
    }

    @Test
    fun theRecordingSourceNamesConsentLoginAndVaultFailures() = runTest {
        var answer: Credentials = Credentials.LoginRequired("Consent required")
        val delegate = object : CredentialSource {
            override suspend fun credentials(): Credentials = answer

            override suspend fun onUnauthorized(rejected: Credentials): Credentials = answer
        }
        val failures = CredentialFailures()
        val states = SessionStates()
        var consent: KubeFailure.ConsentRequired? = KubeFailure.ConsentRequired(login.id, origin, 2)
        val source = RecordingCredentialSource(delegate, login.id, failures, states) { consent }

        assertSame(answer, source.credentials())
        assertEquals(KubeFailure.ConsentRequired(login.id, origin, 2), failures.last)
        assertTrue(!states.isLoginRequired(login.id))

        consent = null
        answer = Credentials.LoginRequired("Log in to use this cluster")
        source.credentials()
        assertEquals(KubeFailure.LoginRequired(login.id), failures.last)
        assertTrue(states.isLoginRequired(login.id))

        answer = Credentials.Unavailable("The login could not be read", KubeFailureException(KubeFailure.VaultLocked))
        source.credentials()
        assertEquals(KubeFailure.VaultLocked, failures.last)

        answer = Credentials.Unavailable("The login cannot be renewed right now", problem = CredentialProblem.PROVIDER_UNREACHABLE)
        source.credentials()
        assertEquals(KubeFailure.Unreachable("The login cannot be renewed right now"), failures.last)

        // What no connection cures is no lost connection: a store that cannot be read, a token the server refuses.
        val refusals = listOf(
            Credentials.Unavailable("The login could not be read", IllegalStateException("disk I/O error")),
            Credentials.Unavailable("The server does not accept this login"),
        )
        for (refusal in refusals) {
            answer = refusal
            source.credentials()
            assertEquals(KubeFailure.Unexpected(refusal.reason), failures.last)
        }

        answer = Credentials.Bearer(Secret("token"))
        source.onUnauthorized(Credentials.Bearer(Secret("old")))
        assertNull(failures.last)
    }

    /** kube-kmp's code tells a server to confirm from a login that ended; the text no longer has to. */
    @Test
    fun theRecordingSourceReadsTheProblem() = runTest {
        val consent = KubeFailure.ConsentRequired(login.id, origin, 2)
        val loginRequired = KubeFailure.LoginRequired(login.id)
        val expected = mapOf<Credentials, Pair<KubeFailure, Boolean>>(
            Credentials.LoginRequired("x", CredentialProblem.SERVER_NOT_CONFIRMED) to (consent to false),
            Credentials.LoginRequired("x", CredentialProblem.CA_CHANGED) to (consent to false),
            Credentials.LoginRequired("x", CredentialProblem.NO_SESSION) to (loginRequired to true),
            Credentials.LoginRequired("x", CredentialProblem.SESSION_EXPIRED) to (loginRequired to true),
            Credentials.LoginRequired("x", CredentialProblem.REAUTHENTICATION_REQUIRED) to (loginRequired to true),
            Credentials.LoginRequired("x", CredentialProblem.ID_TOKEN_REJECTED) to (loginRequired to true),
            Credentials.Unavailable("x", problem = CredentialProblem.STORE_LOCKED) to (KubeFailure.VaultLocked to false),
            Credentials.Unavailable("x", problem = CredentialProblem.PROVIDER_UNREACHABLE) to (KubeFailures.LOGIN_NOT_RENEWED to false),
        )
        for ((answer, outcome) in expected) {
            val failures = CredentialFailures()
            val states = SessionStates()
            val delegate = object : CredentialSource {
                override suspend fun credentials(): Credentials = answer

                override suspend fun onUnauthorized(rejected: Credentials): Credentials = answer
            }
            RecordingCredentialSource(delegate, login.id, failures, states) { consent }.credentials()
            assertEquals(outcome.first, failures.last, "$answer")
            assertEquals(outcome.second, states.isLoginRequired(login.id), "$answer")
        }
    }

    @Test
    fun aLoginFailureIsNamedForTheScreen() {
        assertEquals(KubeFailure.AuthenticationCancelled, OidcRuntime.providerError("access_denied"))
        assertEquals(KubeFailure.LoginFailed(LoginStage.PROVIDER_REFUSED, "invalid_scope"), OidcRuntime.providerError("invalid_scope"))
        assertEquals(
            KubeFailure.VaultLocked,
            OidcRuntime.loginFailure(KubeFailureException(KubeFailure.VaultLocked), RedirectStyle.LOOPBACK, 5.minutes),
        )
        assertEquals(
            KubeFailure.Unexpected("The login failed"),
            OidcRuntime.loginFailure(IllegalStateException("x"), RedirectStyle.LOOPBACK, 5.minutes),
        )
    }
}
