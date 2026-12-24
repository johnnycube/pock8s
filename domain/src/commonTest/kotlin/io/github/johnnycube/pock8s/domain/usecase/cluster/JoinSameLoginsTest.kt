package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Review finding H3: the data of versions up to 0.4.0, with a login for each cluster on one Keycloak client. */
class JoinSameLoginsTest {
    private val clusters = FakeClusterRepository()
    private val identities = FakeIdentityRepository()
    private val consent = FakeIdentityConsentStore()
    private val vault = FakeCredentialVault()
    private val oidc = FakeOidcLogin()

    /** Logs out as the gateway does: the entry of the vault goes. */
    private val deleting = object : OidcLogin by oidc {
        override suspend fun logout(identity: IdentityId): Outcome<Unit> {
            vault.delete(tokensOf(identity.value))
            return oidc.logout(identity)
        }
    }
    private val sessions = FakeClusterSessions()
    private val log = FakeSecurityLog()
    private val store = ClusterStore(clusters, identities, consent, vault)
    private val join = JoinSameLogins(store, deleting, sessions, TestTime(), log)

    private fun login(id: String) = OidcIdentity(IdentityId(id), "https://dex.example.com", "pock8s", listOf("openid", "email"))

    private fun tokensOf(id: String) = VaultRef.forIdentity(IdentityId(id), VaultRef.Purpose.OIDC_TOKENS)

    private fun loggedIn(id: String, account: String? = "ada@example.com") {
        vault.entries[tokensOf(id)] = VaultSecret.OidcTokens(SecretValue("r-$id"), SecretValue("i-$id"), account = account)
    }

    private fun written(id: String, issuer: String) = login(id).copy(issuer = issuer)

    private suspend fun cluster(name: String, login: OidcIdentity): ClusterConfig {
        val pin = CaFingerprint("ab".repeat(32))
        val config = Fixtures.cluster(
            id = name,
            name = name,
            endpoint = Fixtures.endpoint("https://$name.example").withPin(pin),
            auth = AuthRef.Oidc(login.id),
        )
        identities.save(login)
        clusters.save(config)
        consent.allow(login.id, ServerBinding.of(config.endpoint))
        return config
    }

    private fun identityOf(id: String): IdentityId = assertIs<AuthRef.Oidc>(clusters[ClusterId(id)]!!.auth).identity

    @Test
    fun theClustersMoveToOneLoginAndTheListsOfServersAreNotJoined() = runTest {
        val prod = cluster("prod", login("a"))
        val staging = cluster("staging", login("b").copy(issuer = "https://DEX.example.com/", scopes = listOf("email")))
        val test = cluster("test", login("b"))

        join()
        assertEquals(
            setOf(IdentityId("b")),
            setOf(identityOf("prod"), identityOf("staging"), identityOf("test")),
            "the most used one stays",
        )
        assertEquals(prod.copy(auth = staging.auth), clusters[prod.id], "nothing else of the cluster changes")
        assertEquals(setOf(staging.endpoint.origin, test.endpoint.origin), consent.origins(IdentityId("b")), "the user is asked about prod")
        assertEquals(setOf(IdentityId("a"), IdentityId("b")), oidc.logouts.toSet(), "either may hold the other's tokens")
        assertEquals(setOf(prod.id, staging.id, test.id), sessions.renewed.toSet())

        store.removeLeftBehind()
        assertEquals(setOf(IdentityId("b")), identities.identities.value.keys)
        assertTrue(consent.allowed(IdentityId("a")).isEmpty())

        oidc.logouts.clear()
        join()
        assertTrue(oidc.logouts.isEmpty(), "once only")
    }

    /** The provider takes one way of writing its issuer, and only a login with that one has ever logged in. */
    @Test
    fun theLoginThatHasLoggedInKeepsItsWayOfWritingTheIssuer() = runTest {
        cluster("typed", written("a", "https://dex.example.com"))
        cluster("typed-too", written("a", "https://dex.example.com"))
        val right = written("b", "https://dex.example.com/")
        cluster("imported", right)
        loggedIn("b")
        join()
        assertEquals(setOf(right.id), setOf("typed", "typed-too", "imported").map(::identityOf).toSet())
        assertEquals("https://dex.example.com/", identities[right.id]?.issuer)
        assertTrue(vault.entries.isEmpty())
    }

    /** Nobody can tell which of the two works: they stay apart, each with its own session, until one has logged in. */
    @Test
    fun twoWaysOfWritingTheIssuerStayApartUntilOneHasLoggedIn() = runTest {
        cluster("typed", written("a", "https://dex.example.com"))
        cluster("imported", written("b", "https://dex.example.com/"))
        join()
        assertEquals(listOf(IdentityId("a"), IdentityId("b")), listOf("typed", "imported").map(::identityOf))
        assertTrue(oidc.logouts.isEmpty())

        loggedIn("b")
        join()
        assertEquals(setOf(IdentityId("b")), setOf("typed", "imported").map(::identityOf).toSet())
    }

    /** In 0.4.0 the two shared one session, and its tokens went to whichever was used last: only the account tells who logged in. */
    @Test
    fun tokensWithoutAnAccountDoNotProveAWayOfWritingTheIssuer() = runTest {
        cluster("right", written("r", "https://dex.example.com"))
        cluster("wrong", written("w", "https://dex.example.com/"))
        loggedIn("w", account = null)
        join()
        assertEquals(listOf(IdentityId("r"), IdentityId("w")), listOf("right", "wrong").map(::identityOf))
        assertTrue(oidc.logouts.isEmpty())

        loggedIn("r")
        join()
        assertEquals(setOf(IdentityId("r")), setOf("right", "wrong").map(::identityOf).toSet())
    }

    @Test
    fun theSecurityLogNamesTheClustersThatMoved() = runTest {
        cluster("prod", login("a"))
        cluster("test", login("a"))
        cluster("staging", login("b"))
        join()
        val event = log.events.single()
        assertEquals(SecurityEventKind.LOGINS_JOINED, event.kind)
        assertEquals("staging now with the login of prod, test at https://dex.example.com; all logged out", event.detail)
        join()
        assertEquals(1, log.events.size)
    }

    @Test
    fun whatTheLogCannotTakeWaitsForTheNextUnlock() = runTest {
        cluster("prod", login("a"))
        cluster("staging", login("b"))
        log.failure = IllegalStateException("disk full")
        join()
        assertEquals(IdentityId("b"), identityOf("staging"))
        log.failure = null
        join()
        assertEquals(IdentityId("a"), identityOf("staging"))
    }

    /** The entry may hold the other login's tokens, which would then go to the servers of the one that stays. */
    @Test
    fun loginsWhoseTokensAreStillThereAreNotJoined() = runTest {
        cluster("prod", login("a"))
        cluster("staging", login("b"))
        loggedIn("a")
        // A logout that leaves the entry, and says nothing of it.
        assertEquals(Outcome.Success(Unit), JoinSameLogins(store, oidc, sessions, TestTime(), log)())
        assertEquals(IdentityId("b"), identityOf("staging"))
        assertTrue(log.events.isEmpty())

        // Nor when the vault cannot say what is there.
        val unreadable = object : CredentialVault by vault {
            override suspend fun get(ref: VaultRef): Outcome<VaultSecret> = Outcome.Failure(KubeFailure.VaultDamaged)
        }
        JoinSameLogins(ClusterStore(clusters, identities, consent, unreadable), deleting, sessions, TestTime(), log)()
        assertEquals(IdentityId("b"), identityOf("staging"))

        join()
        assertEquals(IdentityId("a"), identityOf("staging"))
    }

    @Test
    fun aLoginWhoseClientSecretIsThereStays() = runTest {
        cluster("prod", login("a"))
        cluster("staging", login("a"))
        cluster("lost", login("b").copy(hasClientSecret = true))
        cluster("test", login("c").copy(hasClientSecret = true))
        val secret = VaultRef.forIdentity(IdentityId("c"), VaultRef.Purpose.CLIENT_SECRET)
        vault.entries[secret] = VaultSecret.ClientSecret(SecretValue("s"))
        join()
        assertEquals(setOf(IdentityId("c")), setOf("prod", "staging", "lost", "test").map(::identityOf).toSet())
        store.removeLeftBehind()
        assertEquals(setOf(secret), vault.entries.keys.toSet())
    }

    @Test
    fun otherSettingsAndTokensFromAFileStayAsTheyAre() = runTest {
        cluster("prod", login("a"))
        cluster("file", login("b").copy(origin = IdentityOrigin.IMPORTED_TOKENS))
        cluster("client", login("c").copy(clientId = "other"))
        cluster("issuer", login("d").copy(issuer = "https://dex.example.com/Realm"))
        cluster("scopes", login("e").copy(scopes = listOf("openid")))
        identities.save(login("unused"))
        val before = clusters.clusters.value
        join()
        assertEquals(before, clusters.clusters.value)
        assertTrue(oidc.logouts.isEmpty())
        assertTrue(sessions.renewed.isEmpty())
    }

    /** A database that fails half way: nobody is asked twice for nothing, and the next unlock does the rest. */
    @Test
    fun whatFailedIsDoneAtTheNextUnlock() = runTest {
        cluster("prod", login("a"))
        cluster("staging", login("b"))
        val busy = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) = error("disk full")
        }
        assertIs<Outcome.Failure>(JoinSameLogins(ClusterStore(busy, identities, consent, vault), oidc, sessions, TestTime(), log)())
        assertEquals(IdentityId("b"), identityOf("staging"))
        assertEquals(Outcome.Success(Unit), join())
        assertEquals(IdentityId("a"), identityOf("staging"))
    }
}
