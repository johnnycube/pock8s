package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogSourceState
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.LogsState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSession
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSummaryStore
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalDatabase
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.home.RefreshClusterSummaries
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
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

    /** Review finding dbgate-3: a database that does not open is the gate's screen, never a crash of the seed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the demo clusters wait for the gate's open and make no statement before it`() = runTest {
        val database = FakeLocalDatabase().apply { opens += true }
        val guarded = object : ClusterRepository by clusters {
            override fun observeAll(): Flow<List<ClusterConfig>> {
                check(database.state.value == DatabaseState.Open) { "a statement before the open" }
                return clusters.observeAll()
            }
        }
        val seeding = launch { DemoClusters.seedOnceOpen(database, guarded, navigation) }
        runCurrent()
        database.open()
        runCurrent()
        assertTrue(seeding.isActive, "the open failed")

        database.open()
        seeding.join()
        assertEquals(DemoClusters.all.size, clusters.observeAll().first().size)
    }

    /** Backlog M7-1: Home's feed and counts of the demo clusters agree with their lists, and the roles narrow them visibly. */
    @Test
    fun `Home summarises each demo cluster as its lists and its role show it`() = runTest {
        DemoClusters.seedIfEmpty(clusters, navigation)
        val refresh = RefreshClusterSummaries(sessions, clusters, navigation, FakeClusterSummaryStore(), time, time)
        val summaries = refresh(DemoClusters.all.map { it.id }).toList()
            .associate { it.cluster to assertIs<Outcome.Success<ClusterSummary>>(it.outcome).value }

        val lab = summaries.getValue(DemoClusters.lab.id)
        assertEquals(NodeCount(ready = 3, total = 4), lab.nodes)
        assertEquals(emptyList(), lab.gaps, "the homelab's admin reads everything")
        assertEquals(HealthState.UNKNOWN, lab.attention.single { it.ref.kind == GroupKind.NODE }.verdict.state)
        val session = DemoClusters.session(DemoClusters.lab.id)
        val failing = listOf("payments", "shop").flatMap { namespace ->
            assertIs<ListState.Ready>(session.resources.table(GroupKind.POD, NamespaceScope.Named(namespace)).value).table.rows
                .filter { it.health.state == HealthState.FAILED }
                .map { it.ref to it.health }
        }
        failing.forEach { (ref, health) -> assertEquals(health, lab.attention.single { it.ref == ref }.verdict, "${ref.name} as its row") }

        val prod = summaries.getValue(DemoClusters.prod.id)
        assertNull(prod.nodes, "a viewer may not list nodes")
        assertTrue(prod.partial)
        assertEquals(setOf("payments"), prod.attention.mapNotNull { it.ref.namespace }.toSet(), "the namespace it last used")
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
    fun `a demo object's fields have the descriptions of a real server's schema`() = runTest {
        val session = DemoClusters.session(DemoClusters.lab.id)
        val image = session.schema.field(GroupKind.POD, SchemaFixtures.path("spec.containers[].image"))
        val described = assertIs<FieldLookup.Described>(assertIs<Outcome.Success<FieldLookup>>(image).value).description
        assertTrue(described.description.orEmpty().startsWith("Container image name."))
        val replicas = session.schema.field(GroupKind.DEPLOYMENT, SchemaFixtures.path("spec.replicas"))
        assertIs<FieldLookup.Described>(assertIs<Outcome.Success<FieldLookup>>(replicas).value)
    }

    @Test
    fun `the deployments the prod cluster opens on are listed and have a detail`() = runTest {
        val session = DemoClusters.session(DemoClusters.prod.id)
        val table = assertIs<ListState.Ready>(session.resources.table(GroupKind.DEPLOYMENT, NamespaceScope.Named("payments")).value).table
        assertEquals(listOf("api", "worker"), table.rows.map { it.ref.name })
        table.rows.forEach { assertIs<ObjectState.Ready>(session.resources.observe(it.ref).first()) }
        assertIs<EventsState.Ready>(session.events.watch(NamespaceScope.Named("payments")).first())
        // Across namespaces only a cluster-wide role may list: the homelab's admin.
        val lab = DemoClusters.session(DemoClusters.lab.id)
        val everywhere = assertIs<ListState.Ready>(lab.resources.table(GroupKind.POD, NamespaceScope.All).value).table.rows
        assertEquals(3 * 7, everywhere.size, "three pods in each of the seven namespaces")
    }

    /** The demo is where the RBAC states are looked at on a device: each cluster is one of the three test roles. */
    @Test
    fun `each demo cluster answers as one of the three roles and denies what that role may not list`() = runTest {
        assertEquals(AccessRoles.all.toSet(), DemoClusters.roles.values.toSet())
        assertEquals(DemoClusters.all.map { it.id }.toSet(), DemoClusters.roles.keys)
        val shop = NamespaceScope.Named("shop")
        val secrets = Fixtures.secrets.groupKind
        val pod = ObjectRef(GroupKind.POD, "shop", "api-7d9f8-x2k4q")
        fun FakeClusterSession.lists(kind: GroupKind, scope: NamespaceScope) = resources.table(kind, scope).value !is ListState.Forbidden

        val viewer = DemoClusters.session(DemoClusters.prod.id)
        assertEquals(AccessRoles.namespaceViewer.subject, viewer.access.subject())
        assertTrue(viewer.lists(GroupKind.POD, shop))
        assertFalse(viewer.lists(secrets, shop))
        assertFalse(viewer.lists(GroupKind.POD, NamespaceScope.All), "the role is bound in namespaces, not across them")
        assertFalse(viewer.lists(GroupKind.NAMESPACE, NamespaceScope.ClusterWide))
        assertIs<EventsState.Ready>(viewer.events.stream(shop).value)
        assertEquals(AccessAnswer.Allowed, viewer.accessCache.answer("shop", ActionPermissions.logs(pod)))

        val narrow = DemoClusters.session(DemoClusters.staging.id)
        assertTrue(narrow.lists(GroupKind.DEPLOYMENT, shop))
        assertFalse(narrow.lists(Fixtures.services.groupKind, shop))
        val events = assertIs<EventsState.Forbidden>(narrow.events.stream(shop).value)
        assertEquals(events, narrow.events.stream(shop, pod).value, "the Events tab of an object is the same list")
        val logs = assertIs<AccessAnswer.Denied>(narrow.accessCache.answer("shop", ActionPermissions.logs(pod)))
        assertEquals(
            "kubectl auth can-i get pods/api-7d9f8-x2k4q --subresource=log -n shop --as=system:serviceaccount:shop:scaler",
            logs.missing.kubectl(),
        )

        val admin = DemoClusters.session(DemoClusters.lab.id)
        assertTrue(Fixtures.catalog.preferred.all { admin.lists(it.groupKind, shop) && admin.lists(it.groupKind, NamespaceScope.All) })
        assertTrue(admin.lists(GroupKind.NAMESPACE, NamespaceScope.ClusterWide))
        assertEquals(AccessAnswer.Allowed, admin.accessCache.answer(null, AccessQuery("list", "", "nodes")))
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
