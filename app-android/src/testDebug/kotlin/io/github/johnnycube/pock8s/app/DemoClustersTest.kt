package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionProbe
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The debug build's demo clusters run through the real session gate; everything else goes to the gateway. */
class DemoClustersTest {
    private val time = TestTime()
    private val clusters = FakeClusterRepository()
    private val navigation = FakeNavigationStateStore()
    private val gateway = FakeClusterSessionFactory()
    private val sessions = DefaultClusterSessions(
        factory = BuildVariant.clusterSessionFactory(gateway),
        clusters = clusters,
        consent = FakeIdentityConsentStore(),
        vault = FakeCredentialVault(),
        probe = FakeConnectionProbe(),
        log = FakeSecurityLog(),
        clock = time,
        timeSource = time,
    )

    @Test
    fun `an empty database gets the demo clusters once and a real one never`() = runTest {
        assertTrue(DemoClusters.seedIfEmpty(clusters, navigation))
        assertEquals(DemoClusters.all.map { it.id }.toSet(), clusters.observeAll().first().map { it.id }.toSet())
        assertEquals(ClusterSelection(DemoClusters.prod.id, DemoClusters.lab.id), navigation.selection.value)
        assertFalse(DemoClusters.seedIfEmpty(clusters, navigation))

        val real = FakeClusterRepository(listOf(Fixtures.cluster()))
        assertFalse(DemoClusters.seedIfEmpty(real, FakeNavigationStateStore()))
        assertEquals(listOf(Fixtures.cluster().id), real.observeAll().first().map { it.id })
    }

    @Test
    fun `a demo cluster opens a fake session with the fixture catalog without a probe or credentials`() = runTest {
        DemoClusters.seedIfEmpty(clusters, navigation)
        DemoClusters.all.forEach { assertTrue(DemoClusters.isDemo(it)) }
        val session = assertIs<Outcome.Success<ClusterSession>>(sessions.open(DemoClusters.prod.id)).value
        assertEquals(DiscoveryState.Ready(Fixtures.catalog), session.discovery.catalog().first())
    }

    @Test
    fun `any other cluster goes to the gateway`() = runTest {
        val real = Fixtures.cluster()
        clusters.save(real.copy(endpoint = real.endpoint.withPin(DemoClusters.prod.endpoint.pin)))
        assertFalse(DemoClusters.isDemo(real))
        sessions.open(real.id)
        assertEquals(listOf(real.id), gateway.configs.map { it.id })
    }
}
