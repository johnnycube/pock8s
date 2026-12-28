package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.guard.AuthorizeSecuritySettings
import io.github.johnnycube.pock8s.domain.guard.SettingsDecision
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterDraft
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DraftCredential
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSession
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeClusterSafety
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.ImportKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.SafetyChange
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DemoSessionFactoryTest {
    /** The whole way through the real session gate: no vault entry and no gateway, also where the phone guards its network. */
    @Test
    fun theDemoOpensWithoutACredentialOrTheGateway() = runTest {
        val kit = DemoKit(this)
        kit.network.permission = LocalNetworkPermission.DENIED
        val session = kit.session()
        assertEquals(ClusterId.DEMO, session.clusterId)
        assertEquals(3, session.table(GroupKind.NODE).rows.size)
        assertTrue(kit.vault.entries.isEmpty())
        assertTrue(kit.gateway.configs.isEmpty())
        assertEquals(emptyList(), kit.network.lookups)
        assertEquals(0, kit.network.requests, "the phone's permission is not asked for")
    }

    /** The gate is the same for the demo: a locked app opens nothing. */
    @Test
    fun aLockedAppOpensNoDemo() = runTest {
        val kit = DemoKit(this)
        val open = kit.session()
        kit.sessions.disposeAll()
        assertEquals(KubeFailure.VaultLocked, kit.sessions.open(ClusterId.DEMO).failureOrNull())
        assertEquals(KubeFailure.SessionClosed, open.summary.serverVersion().failureOrNull())
    }

    /** A real cluster that looks like the demo in everything but its id is the gateway's, with its row as it is. */
    @Test
    fun aClusterThatOnlyLooksLikeTheDemoGoesToTheGatewayUntouched() = runTest {
        val kit = DemoKit(this)
        for (id in listOf("8c1f7a52", "demo", "Demo-cluster", "demo-cluster ")) {
            val twin = kit.row.copy(profile = kit.row.profile.copy(id = ClusterId(id)))
            val session = kit.factory.create(twin)
            assertIs<FakeClusterSession>(session, id)
            assertTrue(twin === kit.gateway.configs.last(), id)
        }
        assertEquals(4, kit.gateway.configs.size)
    }

    /** And the other way round: the demo's id is the demo, whatever a changed row holds, a login included. */
    @Test
    fun theDemosIdNeverReachesTheGateway() = runTest {
        val kit = DemoKit(this)
        val real = kit.row.copy(
            endpoint = Fixtures.endpoint(),
            auth = AuthRef.Token(VaultRef.forCluster(ClusterId.DEMO, VaultRef.Purpose.TOKEN)),
        )
        assertIs<DemoSession>(kit.factory.create(real))
        assertTrue(kit.gateway.configs.isEmpty())
    }

    /**
     * The same through the settings of a cluster: another server typed in for the demo changes its row, not where it is read from.
     * Its name is not even looked up, where the phone guards its network.
     */
    @Test
    fun aServerTypedInForTheDemoIsNeverAsked() = runTest {
        val kit = DemoKit(this)
        kit.network.permission = LocalNetworkPermission.DENIED
        kit.network.localNames += "prod.example.com"
        val open = kit.session()
        val change = SafetyChange(server = Fixtures.endpoint("https://prod.example.com:6443").server)
        val safety = ChangeClusterSafety(kit.clusters, AuthorizeSecuritySettings(kit.verifier) { _, _ -> }, FakeSha256, kit.sessions)
        val asked = assertIs<SettingsDecision.RequiresReauth>(safety(ClusterId.DEMO, change).value())
        assertIs<SettingsDecision.Allowed>(safety(ClusterId.DEMO, change, kit.verifier.issue(asked.purpose)).value())
        assertEquals("prod.example.com", kit.clusters[ClusterId.DEMO]?.endpoint?.server?.origin?.host)
        assertEquals(KubeFailure.SessionClosed, open.summary.serverVersion().failureOrNull())
        assertEquals(3, kit.session().table(GroupKind.NODE).rows.size)
        assertTrue(kit.gateway.configs.isEmpty())
        assertEquals(emptyList(), kit.network.lookups)
    }

    /** A cluster typed in or imported gets an id of its own, also with the demo's name and server, and its token stays in the vault. */
    @Test
    fun anImportNeverBecomesTheDemo() = runTest {
        val kit = DemoKit(this)
        kit.clusters.remove(ClusterId.DEMO)
        val identities = FakeIdentityRepository()
        val store = ClusterStore(kit.clusters, identities, FakeIdentityConsentStore(), kit.vault)
        val import = ImportKubeconfig(kit.clusters, identities, kit.vault, store, SequentialIds("c"), kit.clock, FakeSecurityLog())
        val draft = ClusterDraft(
            "demo",
            "DEMO",
            Environment.PRODUCTION,
            "https://demo.pock8s.invalid:6443",
            credential = DraftCredential.Token(SecretValue("s3cr3t")),
        )
        val id = AddCluster(import)(draft).value().imported.single()
        assertFalse(id.isDemo)
        kit.factory.create(checkNotNull(kit.clusters[id]))
        assertEquals(listOf(id), kit.gateway.configs.map { it.id })
    }

    /** Home opens sessions of its own; they and the screens' session show one world. */
    @Test
    fun everySessionShowsTheSameWorld() = runTest {
        val kit = DemoKit(this)
        val first = kit.factory.create(kit.row).table(GroupKind.POD).rows
        testScheduler.advanceTimeBy(90_000)
        val second = kit.factory.create(kit.row).table(GroupKind.POD).rows
        assertEquals(first.map { it.uid to it.createdAt }, second.map { it.uid to it.createdAt })
    }

    @Test
    fun itStandsBeforeTheOneGateway() = runTest {
        val kit = DemoKit(this)
        assertTrue(kit.factory.standsBefore(kit.gateway))
        assertFalse(kit.factory.standsBefore(FakeClusterSessionFactory()))
        assertTrue(kit.factory.takesOnlyTicketsOf(kit.authority.guard))
        assertFalse(kit.factory.takesOnlyTicketsOf(TestWriteAuthority().guard))
        assertTrue(kit.factory.takesOnlyGrantsOf(kit.authority.secretReveals))
        assertFalse(kit.factory.takesOnlyGrantsOf(TestWriteAuthority().secretReveals))
        assertTrue(kit.factory.listensThrough(kit.listeners))
        assertFalse(kit.factory.listensThrough(SystemLoopbackListeners))
    }
}
