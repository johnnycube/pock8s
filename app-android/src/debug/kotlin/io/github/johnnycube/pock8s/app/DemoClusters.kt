package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSession
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import kotlinx.coroutines.flow.first

/**
 * Debug builds only: three demo clusters, so the shell and the palette can be explored before `data-kube` exists.
 *
 * Each answers as one of the three test roles ([roles]), so the RBAC states can be seen without a cluster.
 *
 * They are ordinary rows of the real, encrypted database, shown only after the real app lock opened the real vault.
 * Only their sessions are fake: [DemoClusterSessionFactory] serves the `domain-testing` fakes, seeded with the fixture
 * catalog (including a CRD), namespaces and the objects of [DemoNamespace], for clusters whose server is under [HOST_SUFFIX] (`.invalid`
 * never resolves, RFC 2606), and hands every other cluster to the refusing stand-in. The clusters send no credentials
 * and their CA is pinned to a made-up fingerprint, so `DefaultClusterSessions` admits them without the vault or a probe.
 */
object DemoClusters {
    const val HOST_SUFFIX: String = ".demo.pock8s.invalid"

    private val demoPin = CaFingerprint("de".repeat(32))

    val prod: ClusterConfig = demo(
        id = "demo-prod",
        name = "demo-prod-eu-1",
        code = "PRD",
        environment = Environment.PRODUCTION,
        writePolicy = WritePolicy.WRITE_WINDOW,
        host = "prod-eu-1",
        defaultNamespace = "payments",
    )
    val staging: ClusterConfig = demo("demo-staging", "demo-staging", "STG", Environment.STAGING, WritePolicy.OPEN, "staging")
    val lab: ClusterConfig = demo("demo-lab", "demo-homelab", "LAB", Environment.LAB, WritePolicy.OPEN, "lab", "default")
    val all: List<ClusterConfig> = listOf(prod, staging, lab)

    /**
     * Each demo cluster answers as one of the three roles every RBAC state is tested with (backlog M4-3), so the states
     * can be seen on a device: the counter row and the locks in the kind picker, disabled actions with their
     * permission, a 403 with the command to copy, and My Access. Production is read as a viewer, staging with the
     * narrow role (no logs, no events, scale only), the homelab as its admin.
     */
    val roles: Map<ClusterId, AccessRole> = mapOf(
        prod.id to AccessRoles.namespaceViewer,
        staging.id to AccessRoles.narrow,
        lab.id to AccessRoles.clusterAdmin,
    )

    private val namespaces = listOf("cert-manager", "default", "ingress-nginx", "kube-system", "monitoring", "payments", "shop")

    fun isDemo(config: ClusterConfig): Boolean = config.endpoint.origin.host.endsWith(HOST_SUFFIX)

    /**
     * Adds the demo clusters and a browsing history to an empty database. A database that holds any cluster is left
     * alone, so the demo never mixes with real clusters and never comes back after they were added.
     */
    suspend fun seedIfEmpty(clusters: ClusterRepository, navigation: NavigationStateStore): Boolean {
        if (clusters.observeAll().first().isNotEmpty()) return false
        all.forEach { clusters.save(it) }
        navigation.saveSelection(ClusterSelection(active = prod.id, previous = lab.id))
        navigation.saveClusterState(prod.id, ClusterNavState(namespace = NamespaceScope.Named("payments"), kind = GroupKind.DEPLOYMENT))
        navigation.setFavourite(prod.id, HistoryType.NAMESPACE, "payments", favourite = true)
        navigation.setFavourite(prod.id, HistoryType.NAMESPACE, "monitoring", favourite = true)
        navigation.setFavourite(prod.id, HistoryType.KIND, "Widget.example.com", favourite = true)
        navigation.touchRecent(prod.id, HistoryType.COMMAND, "deploy kube-system")
        navigation.touchRecent(prod.id, HistoryType.COMMAND, "po -A")
        return true
    }

    /**
     * A fresh fake session for a demo cluster: the fixture catalog, namespaces, and in each namespace the deployments,
     * pods, details, YAML and events of [DemoNamespace], the logs of [DemoLogs], and the field descriptions of
     * [SchemaFixtures], which a real server's schemas hold word for word. It answers the access reviews as
     * the cluster's role of [roles], and what that role may not list answers 403, as a server would.
     */
    fun session(id: ClusterId): FakeClusterSession = FakeClusterSession(id).apply {
        val role = roles[id] ?: AccessRoles.clusterAdmin
        discovery.ready(Fixtures.catalog)
        logs.script = DemoLogs::script
        SchemaFixtures.describe(schema)
        actAs(role, *namespaces.toTypedArray())
        resources.table(GroupKind.NAMESPACE, NamespaceScope.ClusterWide).value =
            ListState.Ready(Fixtures.namespaceTable(*namespaces.toTypedArray()))
        namespaces.forEach { DemoNamespace(it).seed(this) }
        // "All namespaces" is its own watch on a real server; here it is the namespaces' tables and events together.
        listOf(GroupKind.POD, GroupKind.DEPLOYMENT).forEach { kind ->
            val tables = namespaces.map { (resources.table(kind, NamespaceScope.Named(it)).value as ListState.Ready).table }
            resources.table(kind, NamespaceScope.All).value = ListState.Ready(tables.first().copy(rows = tables.flatMap { it.rows }))
        }
        val allEvents = namespaces.flatMap { (events.stream(NamespaceScope.Named(it)).value as EventsState.Ready).events }
        events.stream(NamespaceScope.All).value = EventsState.Ready(allEvents.sortedByDescending { it.lastSeen })
        deny(role)
    }

    /**
     * The fakes serve whatever is put into them. This puts a 403 where [role] may not list: per namespace by the role's
     * rules, and across namespaces and for cluster-scoped kinds unless the role holds cluster-wide.
     */
    private fun FakeClusterSession.deny(role: AccessRole) {
        fun denied(type: ResourceType, namespace: String?): KubeFailure.Forbidden? {
            val query = ActionPermissions.of(ActionVerb.LIST, type)
            val allowed = if (namespace == null) role.clusterWide else role.rules.check(query, namespace) == AccessAnswer.Allowed
            return if (allowed) null else KubeFailure.Forbidden(query, namespace)
        }
        for (type in Fixtures.catalog.preferred) {
            val everywhere = if (type.namespaced) NamespaceScope.All else NamespaceScope.ClusterWide
            denied(type, null)?.let { resources.table(type.groupKind, everywhere).value = ListState.Forbidden(it) }
            if (!type.namespaced) continue
            for (namespace in namespaces) {
                val scope = NamespaceScope.Named(namespace)
                denied(type, namespace)?.let { resources.table(type.groupKind, scope).value = ListState.Forbidden(it) }
            }
        }
        val events = Fixtures.catalog.find(GroupKind.EVENT) ?: return
        denied(events, null)?.let { this.events.stream(NamespaceScope.All).value = EventsState.Forbidden(it) }
        for (namespace in namespaces) {
            val failure = denied(events, namespace) ?: continue
            val scope = NamespaceScope.Named(namespace)
            this.events.stream(scope).value = EventsState.Forbidden(failure)
            // The Events tab of an object asks the same list with a field selector.
            listOf(GroupKind.POD, GroupKind.DEPLOYMENT).forEach { kind ->
                val rows = (resources.table(kind, scope).value as? ListState.Ready)?.table?.rows.orEmpty()
                rows.forEach { this.events.stream(scope, it.ref).value = EventsState.Forbidden(failure) }
            }
        }
    }

    private fun demo(
        id: String,
        name: String,
        code: String,
        environment: Environment,
        writePolicy: WritePolicy,
        host: String,
        defaultNamespace: String? = null,
    ): ClusterConfig = Fixtures.cluster(
        id = id,
        name = name,
        code = code,
        environment = environment,
        writePolicy = writePolicy,
        endpoint = Fixtures.endpoint("https://$host$HOST_SUFFIX:6443", TlsMode.Verified(TrustRoots.System, pin = demoPin)),
        auth = AuthRef.Anonymous,
        defaultNamespace = defaultNamespace,
    )
}

/** Serves [DemoClusters] from the fakes; every other cluster goes to [fallback], which in this app refuses. */
class DemoClusterSessionFactory(private val fallback: ClusterSessionFactory) : ClusterSessionFactory {
    override suspend fun create(config: ClusterConfig): ManagedClusterSession =
        if (DemoClusters.isDemo(config)) DemoClusters.session(config.id) else fallback.create(config)
}
