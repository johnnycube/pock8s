package io.github.johnnycube.pock8s.domain.usecase.cluster

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.forward.UrlScheme
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeTimeToAct
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val login = OidcIdentity(IdentityId("i1"), "https://login.example.com", "kubernetes", listOf("openid"))

class ObserveClustersTest {
    @Test
    fun followsTheRepository() = runTest {
        val clusters = FakeClusterRepository()
        ObserveClusters(clusters)().test {
            assertEquals(emptyList(), awaitItem())
            clusters.save(Fixtures.cluster())
            assertEquals(listOf(Fixtures.cluster()), awaitItem())
        }
    }
}

class RemoveClusterTest {
    private val clusters = FakeClusterRepository()
    private val identities = FakeIdentityRepository(listOf(login))
    private val consent = FakeIdentityConsentStore()
    private val vault = FakeCredentialVault()
    private val sessions = FakeClusterSessions()
    private val navigation = FakeNavigationStateStore()
    private val oidc = FakeOidcLogin()
    private val log = FakeSecurityLog()
    private val forwards = idlePortForwards()
    private val store = ClusterStore(clusters, identities, consent, vault)
    private val reauth = FakeReauthProofVerifier()
    private val authority = TestWriteAuthority(verifier = reauth, clusters = clusters)
    private val window = authority.window
    private val remove = RemoveCluster(clusters, store, sessions, navigation, oidc, TestTime(), log, forwards, authority.window)

    /** A forward reaches the pod with the cluster's credentials, which the removal deletes: it stops first. */
    @Test
    fun stopsTheForwardsOfTheClusterOnly() = runTest {
        val lab = Fixtures.cluster()
        val other = ClusterId("other")
        clusters.save(lab)
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        val mine = assertNotNull(forwards.begin(lab.id, PortForwardTarget(pod, 8080), null, UrlScheme.HTTP))
        val theirs = assertNotNull(forwards.begin(other, PortForwardTarget(pod, 8080), null, UrlScheme.HTTP))

        remove(lab.id)
        val states = forwards.entries.value.associate { it.id to it.state }
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.CLUSTER_REMOVED), states[mine.id])
        assertEquals(PortForwardState.Connecting, states[theirs.id])
        forwards.stopAll(PortForwardStopReason.USER)
    }

    @Test
    fun closesTheSessionAndDeletesSecretsAndSelection() = runTest {
        val lab = Fixtures.cluster()
        clusters.save(lab)
        val ref = (lab.auth as AuthRef.Token).vault
        vault.put(ref, VaultSecret.BearerToken(SecretValue("t")))
        navigation.selection.value = ClusterSelection(lab.id, ClusterId("other"))

        assertEquals(Outcome.Success(Unit), remove(lab.id))
        assertEquals(setOf(lab.id), sessions.disposed.toSet())
        assertTrue(ref in vault.deleted)
        assertNull(clusters[lab.id])
        assertEquals(ClusterSelection(ClusterId("other"), null), navigation.selection.value)
        assertEquals(listOf(SecurityEventKind.CLUSTER_REMOVED), log.events.map { it.kind })
    }

    @Test
    fun aSharedIdentityLosesOnlyThisServer() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", endpoint = Fixtures.endpoint("https://a.example"), auth = AuthRef.Oidc(login.id))
        val b = Fixtures.cluster(id = "b", name = "b", endpoint = Fixtures.endpoint("https://b.example"), auth = AuthRef.Oidc(login.id))
        clusters.save(a)
        clusters.save(b)
        consent.allow(login.id, ServerBinding(a.endpoint.origin))
        consent.allow(login.id, ServerBinding(b.endpoint.origin))

        remove(a.id)
        assertEquals(setOf(b.endpoint.origin), consent.origins(login.id))
        assertEquals(login, identities[login.id])
        assertTrue(oidc.logouts.isEmpty())
    }

    /**
     * The other cluster's row is damaged: it reads as an unsupported login, but its identity column still names the login.
     * Removing the healthy cluster keeps the login, logged in, with its secrets, as the sweep after the unlock does.
     */
    @Test
    fun aDamagedRowThatNamesTheLoginKeepsIt() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        val b = Fixtures.cluster(id = "b", name = "b", auth = AuthRef.Unsupported(UnsupportedAuth.AuthProvider("OIDX")))
        clusters.save(a)
        clusters.save(b)
        clusters.damaged[b.id] = login.id
        val tokens = VaultRef.forIdentity(login.id, VaultRef.Purpose.OIDC_TOKENS)
        vault.put(tokens, VaultSecret.BearerToken(SecretValue("t")))

        assertEquals(Outcome.Success(Unit), remove(a.id))
        assertEquals(login, identities[login.id])
        assertTrue(oidc.logouts.isEmpty(), "the login stays logged in for the damaged row")
        assertTrue(tokens !in vault.deleted)
        assertEquals(listOf(SecurityEventKind.CLUSTER_REMOVED), log.events.map { it.kind })
    }

    @Test
    fun theLastClusterOfAnIdentityTakesItAlong() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        clusters.save(a)
        consent.allow(login.id, ServerBinding(a.endpoint.origin))

        remove(a.id)
        assertNull(identities[login.id])
        assertEquals(listOf(login.id), oidc.logouts)
        assertTrue(consent.allowed(login.id).isEmpty())
        assertTrue(VaultRef.forIdentity(login.id, VaultRef.Purpose.OIDC_TOKENS) in vault.deleted)
        assertEquals(listOf(SecurityEventKind.IDENTITY_REMOVED, SecurityEventKind.CLUSTER_REMOVED), log.events.map { it.kind })
    }

    /**
     * The provider answers the logout slowly, and an import shares the login meanwhile. It does not wait, and keeps the login:
     * the removal looks again, under the lock.
     */
    @Test
    fun anImportThatSharesTheLoginDuringTheLogoutKeepsIt() = runTest {
        val answer = CompletableDeferred<Unit>()
        val slow = object : OidcLogin by oidc {
            override suspend fun logout(identity: IdentityId): Outcome<Unit> = Outcome.Success(answer.await())
        }
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        val b = Fixtures.cluster(id = "b", name = "b", auth = AuthRef.Oidc(login.id))
        val clientSecret = VaultRef.forIdentity(login.id, VaultRef.Purpose.CLIENT_SECRET)
        vault.put(clientSecret, VaultSecret.ClientSecret(SecretValue("s")))
        clusters.save(a)
        consent.allow(login.id, ServerBinding(a.endpoint.origin))
        launch { RemoveCluster(clusters, store, sessions, navigation, slow, TestTime(), log, forwards, authority.window)(a.id) }
        runCurrent()

        val shared = ClusterStore.Login.Shared(login.id, ServerBinding(b.endpoint.origin))
        assertEquals(Outcome.Success(Unit), withTimeout(1.seconds) { store.store(b, emptyMap(), shared) })
        answer.complete(Unit)
        runCurrent()
        assertNull(clusters[a.id])
        assertEquals(b, clusters[b.id])
        assertEquals(login, identities[login.id])
        assertEquals(setOf(b.endpoint.origin), consent.origins(login.id))
        assertTrue(clientSecret in vault.entries)
        assertEquals(listOf(SecurityEventKind.CLUSTER_REMOVED), log.events.map { it.kind })
    }

    /** The other way round: the import looked before the removal and stores after it. A row without its login must not come. */
    @Test
    fun anImportCannotShareALoginThatWasRemovedMeanwhile() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        clusters.save(a)
        remove(a.id)
        val b = Fixtures.cluster(id = "b", name = "b", auth = AuthRef.Oidc(login.id))
        val shared = ClusterStore.Login.Shared(login.id, ServerBinding(b.endpoint.origin))
        assertTrue(store.store(b, emptyMap(), shared) is Outcome.Failure)
        assertTrue(clusters.clusters.value.isEmpty())
        assertTrue(consent.allowed(login.id).isEmpty())
    }

    @Test
    fun aDatabaseThatRefusesTheRemovalIsAFailureAndKeepsTheLogin() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        val broken = object : ClusterRepository by clusters {
            override suspend fun remove(id: ClusterId) = error("disk full")
        }
        clusters.save(a)
        val store = ClusterStore(broken, identities, consent, vault)
        assertTrue(
            RemoveCluster(
                broken,
                store,
                sessions,
                navigation,
                oidc,
                TestTime(),
                log,
                forwards,
                authority.window,
            )(a.id) is Outcome.Failure,
        )
        assertEquals(login, identities[login.id])
        assertTrue(log.events.isEmpty())
    }

    /** The person leaves the screen, or the app locks, while the rows go. The log must still say what went. */
    @Test
    fun aRemovalWhoseCallerIsCancelledFinishesAndIsLogged() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        lateinit var caller: Job
        val leaving = object : ClusterRepository by clusters {
            override suspend fun remove(id: ClusterId) {
                clusters.remove(id)
                caller.cancel()
                yield()
            }
        }
        // Like the real log, which moves to another thread and so notices a cancellation before it writes.
        val onDisk = object : SecurityLog by log {
            override suspend fun record(event: SecurityEvent) {
                yield()
                log.record(event)
            }
        }
        clusters.save(a)
        navigation.selection.value = ClusterSelection(a.id, null)
        val store = ClusterStore(leaving, identities, consent, vault)
        caller = launch { RemoveCluster(leaving, store, sessions, navigation, oidc, TestTime(), onDisk, forwards, authority.window)(a.id) }
        caller.join()
        assertNull(clusters[a.id])
        assertNull(identities[login.id])
        assertNull(navigation.selection.value.active)
        assertEquals(listOf(SecurityEventKind.IDENTITY_REMOVED, SecurityEventKind.CLUSTER_REMOVED), log.events.map { it.kind })
    }

    @Test
    fun aFailingLogDoesNotEndTheRemoval() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        clusters.save(a)
        log.failure = IllegalStateException("disk full")
        assertEquals(Outcome.Success(Unit), remove(a.id))
        assertNull(clusters[a.id])
        assertNull(identities[login.id])
    }

    private suspend fun openWindow(of: ClusterId): OpenWriteWindow.Result =
        authority.openWriteWindow(of, reauth.issue(ReauthPurpose.OpenWriteWindow(of)))

    @Test
    fun theWriteWindowClosesWithItsClusterAndNoOther() = runTest {
        val lab = Fixtures.cluster()
        val other = Fixtures.cluster(id = "other", name = "other")
        for (cluster in listOf(lab, other)) {
            clusters.save(cluster)
            assertIs<OpenWriteWindow.Result.Opened>(openWindow(cluster.id))
        }
        assertEquals(Outcome.Success(Unit), remove(lab.id))
        assertEquals(setOf(other.id), window.windows.value.keys)
        clusters.save(lab)
        assertFalse(window.isOpen(lab.id), "the same id again")
    }

    /** From the first step on nothing more is sent, not only once the row is gone: the logout before that may take long. */
    @Test
    fun theWriteWindowClosesBeforeAnythingElse() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        clusters.save(a)
        openWindow(a.id)
        val steps = mutableListOf<Pair<String, Boolean>>()
        val seen = object : ClusterSessions by sessions {
            override suspend fun dispose(id: ClusterId) {
                steps += "dispose" to window.isOpen(id)
                sessions.dispose(id)
            }
        }
        val asked = object : OidcLogin by oidc {
            override suspend fun logout(identity: IdentityId): Outcome<Unit> {
                steps += "logout" to window.isOpen(a.id)
                return oidc.logout(identity)
            }
        }
        RemoveCluster(clusters, store, seen, navigation, asked, TestTime(), log, forwards, window)(a.id)
        assertEquals(listOf("dispose" to false, "logout" to false, "dispose" to false), steps)
    }

    /**
     * A prompt answered in the middle of the removal opens a window, and a screen that still polls opens a session: the row is
     * there until the last step. Both close again, also when the removal fails.
     */
    @Test
    fun whatOpensDuringARemovalThatFailsIsClosedAgain() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        clusters.save(a)
        val broken = object : ClusterRepository by clusters {
            override suspend fun remove(id: ClusterId) {
                assertIs<OpenWriteWindow.Result.Opened>(openWindow(id))
                sessions.open(id)
                error("disk full")
            }
        }
        val store = ClusterStore(broken, identities, consent, vault)
        val removed = RemoveCluster(broken, store, sessions, navigation, oidc, TestTime(), log, forwards, window)(a.id)
        assertTrue(removed is Outcome.Failure)
        assertFalse(window.isOpen(a.id))
        assertTrue(sessions.live.value.isEmpty())
    }

    @Test
    fun whatOpensDuringARemovalThatIsCancelledIsClosedAgain() = runTest {
        val a = Fixtures.cluster(id = "a", name = "a", auth = AuthRef.Oidc(login.id))
        clusters.save(a)
        val waiting = object : OidcLogin by oidc {
            override suspend fun logout(identity: IdentityId): Outcome<Unit> {
                assertIs<OpenWriteWindow.Result.Opened>(openWindow(a.id))
                sessions.open(a.id)
                awaitCancellation()
            }
        }
        val removal = launch { RemoveCluster(clusters, store, sessions, navigation, waiting, TestTime(), log, forwards, window)(a.id) }
        runCurrent()
        assertTrue(window.isOpen(a.id))
        removal.cancelAndJoin()
        assertFalse(window.isOpen(a.id))
        assertTrue(sessions.live.value.isEmpty())
        assertNotNull(clusters[a.id])
    }

    @Test
    fun removingAnUnknownClusterIsANoOp() = runTest {
        assertEquals(Outcome.Success(Unit), remove(ClusterId("gone")))
        assertTrue(log.events.isEmpty())
    }
}

class GrantServerConsentTest {
    @Test
    fun allowsTheIdentityOnThisServerAndCa() = runTest {
        val clusters = FakeClusterRepository()
        val consent = FakeIdentityConsentStore()
        val log = FakeSecurityLog()
        val pinned = Fixtures.endpoint().withPin(io.github.johnnycube.pock8s.domain.model.CaFingerprint("aa".repeat(32)))
        val cluster = Fixtures.cluster(auth = AuthRef.Oidc(login.id), endpoint = pinned)
        clusters.save(cluster)
        val sibling = Fixtures.cluster(id = "b", name = "b", auth = AuthRef.Oidc(login.id), endpoint = pinned)
        clusters.save(sibling)
        clusters.save(
            Fixtures.cluster(id = "c", name = "c", auth = AuthRef.Oidc(login.id), endpoint = Fixtures.endpoint("https://c.example")),
        )
        val sessions = FakeClusterSessions()
        val grant = GrantServerConsent(clusters, consent, TestTime(), log, sessions)

        assertEquals(Outcome.Success(Unit), grant(cluster.id))
        assertEquals(setOf(ServerBinding.of(pinned)), consent.allowed(login.id))
        assertEquals(listOf(SecurityEventKind.SERVER_CONSENT_GRANTED), log.events.map { it.kind })
        assertEquals(setOf(cluster.id, sibling.id), sessions.renewed.toSet(), "the clusters the consent covers get past the gate")
        assertEquals(1, sessions.revisions.value.resolutionsOf(cluster.id), "a consent resolves")
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(ClusterId("x"))), grant(ClusterId("x")))
    }

    /** Trust that cannot be logged is not given, and the screen says so instead of the app closing. */
    @Test
    fun aConsentThatCannotBeLoggedIsNotGiven() = runTest {
        val cluster = Fixtures.cluster(auth = AuthRef.Oidc(login.id))
        val consent = FakeIdentityConsentStore()
        val log = FakeSecurityLog().apply { failure = IllegalStateException("disk full") }
        val grant = GrantServerConsent(FakeClusterRepository(listOf(cluster)), consent, TestTime(), log, FakeClusterSessions())
        assertTrue(grant(cluster.id) is Outcome.Failure)
        assertTrue(consent.allowed(login.id).isEmpty())
    }

    @Test
    fun onlyOidcClustersHaveConsent() = runTest {
        val clusters = FakeClusterRepository(listOf(Fixtures.cluster()))
        val sessions = FakeClusterSessions()
        val result =
            GrantServerConsent(clusters, FakeIdentityConsentStore(), TestTime(), FakeSecurityLog(), sessions)(Fixtures.cluster().id)
        assertTrue(result is Outcome.Failure)
        assertTrue(sessions.renewed.isEmpty())
    }
}

class LoginIdentityTest {
    private val identities = FakeIdentityRepository(listOf(login))
    private val lab = Fixtures.cluster(auth = AuthRef.Oidc(login.id))
    private val other = Fixtures.cluster(id = "token", name = "token")
    private val clusters = FakeClusterRepository(listOf(lab, other))
    private val vault = FakeCredentialVault()
    private val oidc = FakeOidcLogin()
    private val sessions = FakeClusterSessions()
    private val pending = PendingLogins(FakeTimeToAct())
    private val network = FakeLocalNetworkAccess()
    private val loginIdentity = login(oidc)

    private fun login(oidc: OidcLogin) =
        LoginIdentity(identities, clusters, vault, oidc, sessions, pending, CheckLocalNetwork(network))

    @Test
    fun logsInThroughTheProvider() = runTest {
        assertEquals(Outcome.Success(Unit), loginIdentity(login.id, RedirectStyle.LOOPBACK))
        assertEquals(listOf(login.id), oidc.logins)
        assertEquals(IdentitySession.Active(expiresAt = null), oidc.sessionOf(login.id).value)
    }

    @Test
    fun theLoginTakesTheRedirectItIsGiven() = runTest {
        loginIdentity(login.id, RedirectStyle.APP_LINK)
        loginIdentity(login.id, RedirectStyle.LOOPBACK)
        assertEquals(listOf(RedirectStyle.APP_LINK, RedirectStyle.LOOPBACK), oidc.redirects)
    }

    @Test
    fun aLoginRenewsTheClustersOfTheIdentitySoTheirScreensRecover() = runTest {
        loginIdentity(login.id, RedirectStyle.LOOPBACK)
        assertEquals(listOf(lab.id), sessions.renewed)
        assertEquals(1, sessions.revisions.value.resolutionsOf(lab.id), "a login resolves")

        sessions.renewed.clear()
        oidc.loginResult = Outcome.Failure(KubeFailure.Timeout)
        loginIdentity(login.id, RedirectStyle.LOOPBACK)
        assertTrue(sessions.renewed.isEmpty())
    }

    @Test
    fun theLoginIsPendingWhileTheBrowserIsOpen() = runTest {
        var pendingDuringLogin = -1
        val watching = object : OidcLogin by oidc {
            override suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> {
                pendingDuringLogin = pending.count.value
                return Outcome.Failure(KubeFailure.AuthenticationCancelled)
            }
        }
        login(watching)(login.id, RedirectStyle.LOOPBACK)
        assertEquals(1, pendingDuringLogin)
        assertEquals(0, pending.count.value)
    }

    /** The sweep or a removal took the identity while the browser was open. */
    @Test
    fun aLoginOfAnIdentityThatIsGoneMeanwhileLeavesNoTokens() = runTest {
        val tokens = VaultRef.forIdentity(login.id, VaultRef.Purpose.OIDC_TOKENS)
        val slow = object : OidcLogin by oidc {
            override suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> {
                clusters.remove(lab.id)
                ClusterStore(clusters, identities, FakeIdentityConsentStore(), vault).removeLeftBehind()
                return vault.put(tokens, VaultSecret.OidcTokens(SecretValue("r"), null))
            }

            override suspend fun logout(identity: IdentityId): Outcome<Unit> {
                vault.delete(tokens)
                return Outcome.Success(Unit)
            }
        }
        val result = login(slow)(login.id, RedirectStyle.LOOPBACK)
        assertTrue(result is Outcome.Failure)
        assertTrue(vault.entries.isEmpty())
        assertTrue(sessions.renewed.isEmpty())
    }

    /** Android 17 blocks the provider on the LAN as it does a cluster there, and it looks like a timeout. */
    @Test
    fun aProviderOnTheLocalNetworkNeedsThePermissionBeforeTheBrowserOpens() = runTest {
        network.permission = LocalNetworkPermission.NOT_ASKED
        network.localNames += "login.example.com"
        val denied = KubeFailure.LocalNetworkDenied(
            ServerOrigin(ServerScheme.HTTPS, "login.example.com", 443),
            LocalNetworkPermission.NOT_ASKED,
        )
        assertEquals(Outcome.Failure(denied), loginIdentity(login.id, RedirectStyle.LOOPBACK))
        assertTrue(oidc.logins.isEmpty())

        network.permission = LocalNetworkPermission.GRANTED
        assertEquals(Outcome.Success(Unit), loginIdentity(login.id, RedirectStyle.LOOPBACK))
    }

    @Test
    fun aProviderOnTheInternetNeedsNoPermission() = runTest {
        network.permission = LocalNetworkPermission.NOT_ASKED
        assertEquals(Outcome.Success(Unit), loginIdentity(login.id, RedirectStyle.LOOPBACK))
    }

    /** The name did not resolve for the check and resolved to a LAN address for the connection. */
    @Test
    fun aProviderThatWasNotReachedIsCheckedOnceMore() = runTest {
        network.permission = LocalNetworkPermission.DENIED
        for (failure in listOf(
            KubeFailure.LoginFailed(LoginStage.PROVIDER),
            KubeFailure.LoginFailed(LoginStage.EXCHANGE_UNREACHABLE),
            KubeFailure.Timeout,
            KubeFailure.LoginFailed(LoginStage.TOKENS_REJECTED),
        )) {
            network.localNames.clear()
            val failing = object : OidcLogin by oidc {
                override suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> {
                    network.localNames += "login.example.com"
                    return Outcome.Failure(failure)
                }
            }
            val shown = (login(failing)(login.id, RedirectStyle.LOOPBACK) as Outcome.Failure).failure
            val reached = failure == KubeFailure.LoginFailed(LoginStage.TOKENS_REJECTED)
            assertEquals(!reached, shown is KubeFailure.LocalNetworkDenied, "$failure")
        }
    }

    @Test
    fun refusesWhileTheVaultCannotStoreTheTokens() = runTest {
        vault.lock()
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), loginIdentity(login.id, RedirectStyle.LOOPBACK))
        assertTrue(oidc.logins.isEmpty())
    }

    @Test
    fun unknownIdentitiesFail() = runTest {
        assertTrue(loginIdentity(IdentityId("nope"), RedirectStyle.LOOPBACK) is Outcome.Failure)
    }
}
