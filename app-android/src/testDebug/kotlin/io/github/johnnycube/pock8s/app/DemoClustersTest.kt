package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogSourceState
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.LogsState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionProbe
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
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
        checkLocalNetwork = CheckLocalNetwork(FakeLocalNetworkAccess()),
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

    @Test
    fun `every demo pod has a detail, its YAML and its events, so the browse screens show real content`() = runTest {
        val session = DemoClusters.session(DemoClusters.prod.id)
        val pods = assertIs<ListState.Ready>(session.resources.table(GroupKind.POD, NamespaceScope.Named("payments")).value).table.rows
        pods.forEach { row ->
            val detail = assertIs<ObjectState.Ready>(session.resources.observe(row.ref).first()).detail
            assertEquals(row.health.state, detail.health.state, "the detail agrees with the row about ${row.ref.name}")
            assertTrue(detail.owners.isNotEmpty(), "${row.ref.name} has an owner chain")
            val yaml = assertIs<Outcome.Success<String>>(session.resources.yaml(row.ref, SecretMasking.policyFor(GroupKind.POD))).value
            assertTrue("name: ${row.ref.name}" in yaml)
            val events = assertIs<EventsState.Ready>(session.events.watch(NamespaceScope.Named("payments"), row.ref).first())
            assertTrue(events.events.all { it.involved == row.ref })
        }
        val crashing = pods.single { it.health.state == HealthState.FAILED }.ref
        val crashEvents = assertIs<EventsState.Ready>(session.events.watch(NamespaceScope.Named("payments"), crashing).first()).events
        assertTrue(crashEvents.any { it.reason == "BackOff" })
    }

    @Test
    fun `the deployments the prod cluster opens on are listed and have a detail`() = runTest {
        val session = DemoClusters.session(DemoClusters.prod.id)
        val table = assertIs<ListState.Ready>(session.resources.table(GroupKind.DEPLOYMENT, NamespaceScope.Named("payments")).value).table
        assertEquals(listOf("api", "worker"), table.rows.map { it.ref.name })
        table.rows.forEach { assertIs<ObjectState.Ready>(session.resources.observe(it.ref).first()) }
        assertIs<EventsState.Ready>(session.events.watch(NamespaceScope.Named("payments")).first())
        val everywhere = assertIs<ListState.Ready>(session.resources.table(GroupKind.POD, NamespaceScope.All).value).table.rows
        assertEquals(3 * 7, everywhere.size, "three pods in each of the seven namespaces")
    }

    @Test
    fun `the demo logs show a workload's containers, a crash in the previous log and a pod that waits for a node`() = runTest {
        DemoClusters.seedIfEmpty(clusters, navigation)
        val follow = FollowLogs(sessions, time)
        val prod = DemoClusters.prod.id
        fun LogsState.texts() = entries.filterIsInstance<LogEntry.Line>().map { it.line.text }

        val api = follow(prod, LogTarget.Workload(ObjectRef(GroupKind.DEPLOYMENT, "payments", "api")))
            .first { state -> state.texts().any { it.startsWith("{") } && state.texts().any { "GET /" in it } }
        assertEquals(
            setOf("api-7d9f8-9mzt1/api", "api-7d9f8-9mzt1/proxy", "api-7d9f8-x2k4q/api", "api-7d9f8-x2k4q/proxy"),
            api.sources.map { "${it.source.pod}/${it.source.container}" }.toSet(),
        )

        val crashing = LogTarget.Container(ObjectRef(GroupKind.POD, "payments", "api-7d9f8-9mzt1"), "api")
        val previous = follow(prod, crashing, LogOptions(previous = true)).first { state -> state.texts().isNotEmpty() }
        assertTrue(previous.texts().last().contains("database unreachable"))

        val pending = follow(prod, LogTarget.Pod(ObjectRef(GroupKind.POD, "payments", "worker-55c6-ql8vp")))
            .first { state -> state.sources.any { it.state is LogSourceState.Retrying } }
        val waiting = assertIs<LogSourceState.Retrying>(pending.sources.single().state).failure
        assertEquals(LogFailure.WaitingToStart("Unschedulable: 0/3 nodes are available: 3 Insufficient cpu."), waiting)
    }
}
