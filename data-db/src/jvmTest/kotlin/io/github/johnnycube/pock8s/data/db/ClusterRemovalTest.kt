package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.db.QueryResult
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.ClusterSettings
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.RemoveCluster
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Removing a cluster leaves no row behind. Runs the domain's RemoveCluster against the real adapters, so the test
 * covers the use case's calls and the schema's cascades together. The security log is the one table that keeps the
 * cluster's id: it records the removal itself.
 */
class ClusterRemovalTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val time = TestTime()
    private val clusters = SqlClusterRepository(db.database, EmptyCoroutineContext)
    private val identities = SqlIdentityRepository(db.database, EmptyCoroutineContext)
    private val consent = SqlIdentityConsentStore(db.database, EmptyCoroutineContext)
    private val navigation = SqlNavigationStateStore(db.database, EmptyCoroutineContext)
    private val cache = SqlHttpCache(db.database, EmptyCoroutineContext, time)
    private val summaries = SqlClusterSummaryStore(db.database, EmptyCoroutineContext)
    private val log = SqlSecurityLog(db.database, EmptyCoroutineContext, time)
    private val vault = FakeCredentialVault()
    private val sessions = FakeClusterSessions()
    private val oidc = FakeOidcLogin()
    private val store = ClusterStore(clusters, identities, consent, vault)
    private val remove = RemoveCluster(
        clusters,
        store,
        sessions,
        navigation,
        oidc,
        time,
        log,
        idlePortForwards(),
        TestWriteAuthority().window,
    )

    private val identity = OidcIdentity(IdentityId("idp-lab"), "https://dex.lab.example.com", "pock8s", listOf("openid"))
    private val lab = Fixtures.cluster(id = "lab", auth = AuthRef.Oidc(identity.id))
    private val keep = Fixtures.cluster(id = "keep", name = "keep", code = "KEP", endpoint = Fixtures.endpoint("https://keep.example.com"))

    private suspend fun fill(cluster: ClusterId) {
        navigation.saveClusterState(cluster, ClusterNavState(namespace = NamespaceScope.Named("shop"), kind = GroupKind.POD))
        HistoryType.entries.forEach { type ->
            navigation.touchRecent(cluster, type, "value")
            navigation.setFavourite(cluster, type, "value", true)
        }
        navigation.saveListPrefs(cluster, GroupKind.POD, ListPrefs(wideColumns = true))
        cache.put(cluster, "/apis/apps/v1", "\"1\"", byteArrayOf(1, 2, 3))
        cache.put(cluster, "/openapi/v3/api/v1", null, byteArrayOf(4))
        summaries.save(cluster, LastKnownSummary(time.now(), "v1.34.2", NodeCount(3, 3), failed = 1, warnings = 2))
        SqlClusterSettingsStore(db.database, db.context).update(cluster) { ClusterSettings(PrometheusSetting(PrometheusMode.OFF)) }
        val queries = db.database.navigationQueries
        queries.upsertClusterRecent(cluster.value, queries.nextClusterRecentSeq().executeAsOne())
    }

    @Test
    fun `removing a cluster deletes its rows in every table and its identity's consent`() = runTest {
        identities.save(identity)
        clusters.save(lab)
        clusters.save(keep)
        consent.allow(identity.id, ServerBinding.of(lab.endpoint))
        fill(lab.id)
        fill(keep.id)
        navigation.saveSelection(ClusterSelection(active = lab.id, previous = keep.id))

        assertEquals(Outcome.Success(Unit), remove(lab.id))

        val leftovers = db.tables().filter { it != "security_log" }.flatMap { table ->
            columns(table).filter { column -> count(table, column, lab.id.value) + count(table, column, identity.id.value) > 0 }
                .map { "$table.$it" }
        }
        assertEquals(emptyList(), leftovers)
        assertEquals(ClusterSelection(active = keep.id), navigation.selection().first())
        assertEquals(0, db.rows("identity") + db.rows("identity_server_binding"))
        assertEquals(listOf("value"), navigation.recents(keep.id, HistoryType.NAMESPACE).first())
        assertEquals(2, db.rows("http_cache"))
        assertEquals(1, db.rows("cluster_settings"))
        assertEquals(setOf(keep.id), summaries.observeAll().first().keys)
        assertTrue(log.newest(10).first().any { it.kind == SecurityEventKind.CLUSTER_REMOVED.name && it.cluster == lab.id })
    }

    private fun columns(table: String): List<String> = db.driver.executeQuery(
        identifier = null,
        sql = "PRAGMA table_info($table)",
        mapper = { cursor -> QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(1)!!) }) },
        parameters = 0,
    ).value

    private fun count(table: String, column: String, value: String): Long = db.driver.executeQuery(
        identifier = null,
        sql = "SELECT count(*) FROM $table WHERE $column = ?",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0)!! else 0L) },
        parameters = 1,
        binders = { bindString(0, value) },
    ).value
}
