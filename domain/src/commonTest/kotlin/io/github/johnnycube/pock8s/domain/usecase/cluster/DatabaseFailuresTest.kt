package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.guard.AuthorizeSecuritySettings
import io.github.johnnycube.pock8s.domain.guard.SecurityAuditLog
import io.github.johnnycube.pock8s.domain.guard.SettingsDecision
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionProbe
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeKubeconfigReader
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * A local database that cannot be read or written (full, damaged, its file gone) never ends the app: each use case a screen
 * starts answers with a failure the screen shows, which names the step and the exception's class, never its text.
 */
class DatabaseFailuresTest {
    private val identity = OidcIdentity(IdentityId("i1"), "https://login.example.com", "kubernetes", listOf("openid"))
    private val oidc = Fixtures.cluster(auth = AuthRef.Oidc(identity.id))
    private val clusters = FakeClusterRepository(listOf(oidc))
    private val consent = FakeIdentityConsentStore()
    private val log = FakeSecurityLog()
    private val sessions = FakeClusterSessions()

    private class Broken : IllegalStateException("SQLITE_FULL: row 'secret-name'")

    private val unreadable = object : ClusterRepository by clusters {
        override fun observeAll(): Flow<List<ClusterConfig>> = flow { throw Broken() }

        override suspend fun find(id: ClusterId): ClusterConfig = throw Broken()
    }

    private val unwritable = object : ClusterRepository by clusters {
        override suspend fun save(config: ClusterConfig) = throw Broken()
    }

    private fun assertShown(step: String, outcome: Outcome<*>) {
        val failure = assertIs<KubeFailure.Unexpected>(assertIs<Outcome.Failure>(outcome).failure)
        assertEquals("$step failed: Broken", failure.message)
    }

    @Test
    fun theReviewOfAKubeconfig() = runTest {
        val reader = FakeKubeconfigReader(Outcome.Success(KubeconfigPreview(listOf(Fixtures.tokenContext("homelab")))))
        val preview = PreviewKubeconfig(reader, unreadable, FakeIdentityRepository())
        assertShown("Reading the stored clusters", preview(KubeconfigSource(SecretValue("apiVersion: v1"))))
    }

    @Test
    fun theConsentToAServer() = runTest {
        val failing = object : IdentityConsentStore by consent {
            override suspend fun allow(identity: IdentityId, binding: ServerBinding) = throw Broken()
        }
        assertShown("Saving the consent", GrantServerConsent(clusters, failing, TestTime(), log, sessions)(oidc.id))
    }

    @Test
    fun theLogin() = runTest {
        val identities = object : IdentityRepository by FakeIdentityRepository(listOf(identity)) {
            override suspend fun find(id: IdentityId): OidcIdentity = throw Broken()
        }
        val login = LoginIdentity(identities, clusters, FakeCredentialVault(), FakeOidcLogin(), sessions, PendingLogins())
        assertShown("The login", login(identity.id, RedirectStyle.LOOPBACK))
    }

    @Test
    fun theRemovalOfACluster() = runTest {
        val store = ClusterStore(unreadable, FakeIdentityRepository(), consent, FakeCredentialVault())
        val remove =
            RemoveCluster(unreadable, store, sessions, FakeNavigationStateStore(), FakeOidcLogin(), TestTime(), log, idlePortForwards())
        assertShown("Removal", remove(oidc.id))
    }

    /** The cluster's settings: its name and code. */
    @Test
    fun theNameOfACluster() = runTest {
        assertShown("Saving the name", RenameCluster(unwritable)(oidc.id, "renamed", "REN"))
        assertShown("Saving the name", RenameCluster(unreadable)(oidc.id, "renamed", "REN"))
    }

    /** The trust screen's first call, as it opens, and its "Grant access", which reads the clusters it renews. */
    @Test
    fun theTrustScreen() = runTest {
        val probe = ProbeServer(unreadable, FakeConnectionProbe(), CheckLocalNetwork(FakeLocalNetworkAccess()))
        assertShown("Reading the cluster", probe(oidc.id))
        val access = FakeLocalNetworkAccess(LocalNetworkPermission.NOT_ASKED)
        assertEquals(LocalNetworkPermission.GRANTED, RequestLocalNetworkAccess(access, sessions, unreadable)())
    }

    /** The star of a cluster in the shell's picker. */
    @Test
    fun theFavouriteCluster() = runTest {
        assertShown("Pinning the cluster", PinCluster(unwritable)(oidc.id, pinned = true))
    }

    @Test
    fun theRedirectOfALogin() = runTest {
        assertShown("Saving the redirect", ChangeLoginRedirect(unwritable, log, TestTime())(oidc.id, RedirectStyle.APP_LINK))
    }

    /** The log line goes first, as trust that cannot be logged is not given; a save that fails after it is still shown. */
    @Test
    fun theFirstPin() = runTest {
        val pin = PinServerCa(unwritable, consent, TestTime(), log, sessions)
        assertShown("Pinning the CA", pin(oidc.id, CaFingerprint("ab".repeat(32))))
    }

    /** The audit entry of [AuthorizeSecuritySettings] is in the database too. */
    @Test
    fun aSettingsChangeWhoseAuditEntryCannotBeWritten() = runTest {
        val verifier = FakeReauthProofVerifier()
        val authorize = AuthorizeSecuritySettings(verifier, SecurityAuditLog { _, _ -> throw Broken() })
        val change = ChangeClusterSafety(clusters, authorize, FakeSha256, sessions)
        val lower = SafetyChange(writePolicy = WritePolicy.OPEN)
        val required = assertIs<SettingsDecision.RequiresReauth>(assertIs<Outcome.Success<SettingsDecision>>(change(oidc.id, lower)).value)
        assertShown("Saving the settings", change(oidc.id, lower, verifier.issue(required.purpose)))
        assertShown("Saving the settings", ChangeClusterSafety(unreadable, authorize, FakeSha256, sessions)(oidc.id, lower))
    }

    @Test
    fun aChangedCa() = runTest {
        val pinned = Fixtures.cluster(id = "pinned", endpoint = Fixtures.endpoint().withPin(CaFingerprint("aa".repeat(32))))
        clusters.save(pinned)
        val verifier = FakeReauthProofVerifier()
        val accept = AcceptCaChange(unwritable, AuthorizeSecuritySettings(verifier) { _, _ -> }, FakeSha256, consent, sessions)
        val presented = CaFingerprint("bb".repeat(32))
        val required =
            assertIs<SettingsDecision.RequiresReauth>(assertIs<Outcome.Success<SettingsDecision>>(accept(pinned.id, presented)).value)
        assertShown("Accepting the new CA", accept(pinned.id, presented, verifier.issue(required.purpose)))
    }
}
