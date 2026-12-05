package io.github.johnnycube.pock8s.data.db

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Recents and favourites that belong to no single cluster: recently used clusters and kinds used everywhere. No domain
 * port reads them yet (the palette's ranking will); the queries are fixed here so the schema is the first version.
 */
class GlobalHistoryQueriesTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val queries = db.database.navigationQueries
    private val clusters = SqlClusterRepository(db.database, EmptyCoroutineContext)

    private fun touchKind(value: String) {
        queries.upsertGlobalRecent("KIND", value, queries.nextGlobalRecentSeq("KIND").executeAsOne())
        queries.trimGlobalRecents("KIND", 2)
    }

    private fun touchCluster(id: String) {
        queries.upsertClusterRecent(id, queries.nextClusterRecentSeq().executeAsOne())
    }

    @Test
    fun `global kind recents are most recent first and capped`() {
        listOf("Pod", "Deployment.apps", "Pod", "Job.batch").forEach(::touchKind)
        assertEquals(listOf("Job.batch", "Pod"), queries.selectGlobalRecents("KIND").executeAsList())
    }

    @Test
    fun `global kind favourites keep their order`() {
        listOf("Pod", "Deployment.apps", "Pod").forEach {
            queries.insertGlobalFavourite("KIND", it, queries.nextGlobalFavouritePosition("KIND").executeAsOne())
        }
        queries.deleteGlobalFavourite("KIND", "Pod")
        queries.insertGlobalFavourite("KIND", "Pod", queries.nextGlobalFavouritePosition("KIND").executeAsOne())
        assertEquals(listOf("Deployment.apps", "Pod"), queries.selectGlobalFavourites("KIND").executeAsList())
    }

    @Test
    fun `only kinds are global, because namespace and object names belong to a cluster`() {
        db.assertRejected("INSERT INTO global_recent (type, value, used_seq) VALUES ('NAMESPACE', 'payments', 1)")
        db.assertRejected("INSERT INTO global_favourite (type, value, position) VALUES ('COMMAND', ':ctx prod', 1)")
    }

    @Test
    fun `recently used clusters follow their cluster`() = runTest {
        clusters.save(Fixtures.cluster(id = "a"))
        clusters.save(Fixtures.cluster(id = "b"))
        listOf("a", "b", "a").forEach(::touchCluster)
        assertEquals(listOf("a", "b"), queries.selectClusterRecents().executeAsList())
        clusters.remove(ClusterId("a"))
        assertEquals(listOf("b"), queries.selectClusterRecents().executeAsList())
        db.assertRejected("INSERT INTO cluster_recent (cluster_id, used_seq) VALUES ('ghost', 9)")
    }
}
