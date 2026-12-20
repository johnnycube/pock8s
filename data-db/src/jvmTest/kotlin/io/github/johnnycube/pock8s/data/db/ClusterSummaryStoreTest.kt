package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/** Backlog M7-1: what Home keeps of a cluster across restarts, and that it is numbers and a time, nothing else. */
class ClusterSummaryStoreTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val clusters = SqlClusterRepository(db.database, EmptyCoroutineContext)
    private val store = SqlClusterSummaryStore(db.database, EmptyCoroutineContext)
    private val lab = Fixtures.cluster()
    private val known = LastKnownSummary(Fixtures.Now, "v1.34.2+k3s1", NodeCount(ready = 2, total = 3), failed = 2, warnings = 5)

    @Test
    fun `a summary loads back unchanged and the next one replaces it`() = runTest {
        clusters.save(lab)
        store.observeAll().test {
            assertEquals(emptyMap(), awaitItem())
            store.save(lab.id, known)
            assertEquals(mapOf(lab.id to known), awaitItem())
            val later = known.copy(checkedAt = Fixtures.Now + 5.minutes, nodes = null, failed = 0, warnings = 0, partial = true)
            store.save(lab.id, later)
            assertEquals(mapOf(lab.id to later), awaitItem())
        }
        assertEquals(1, db.rows("cluster_summary"))
    }

    @Test
    fun `a summary goes with its cluster and none is kept for a cluster that is gone`() = runTest {
        clusters.save(lab)
        store.save(lab.id, known)
        clusters.remove(lab.id)
        assertEquals(0, db.rows("cluster_summary"))

        store.save(lab.id, known)
        store.save(ClusterId("never-there"), known)
        assertEquals(emptyMap(), store.observeAll().first())
    }

    @Test
    fun `the table has no column that could hold the name of an object`() {
        val columns = db.driver.executeQuery(
            identifier = null,
            sql = "PRAGMA table_info(cluster_summary)",
            mapper = { cursor ->
                QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(1)!! to cursor.getString(2)!!) })
            },
            parameters = 0,
        ).value
        assertEquals(
            listOf(
                "cluster_id" to "TEXT",
                "checked_at" to "INTEGER",
                "server_version" to "TEXT",
                "nodes_ready" to "INTEGER",
                "nodes_total" to "INTEGER",
                "failed" to "INTEGER",
                "warnings" to "INTEGER",
                "partial" to "INTEGER",
            ),
            columns,
            "text from the cluster is the version only; a new text column needs the storage rules of the spec read again",
        )
    }

    @Test
    fun `a version text a server made too long is cut and numbers a server cannot have are refused`() = runTest {
        clusters.save(lab)
        store.save(lab.id, known.copy(serverVersion = "v".repeat(500)))
        assertEquals("v".repeat(64), store.observeAll().first().getValue(lab.id).serverVersion)
        val emoji = "\uD83D\uDE00"
        store.save(lab.id, known.copy(serverVersion = "v".repeat(63) + emoji + "v"))
        assertEquals("v".repeat(63) + emoji, store.observeAll().first().getValue(lab.id).serverVersion, "64 characters, the last one whole")
        db.assertRejected(
            "INSERT OR REPLACE INTO cluster_summary (cluster_id, checked_at, server_version, failed, warnings, partial) " +
                "VALUES ('lab', 1, '${"v".repeat(65)}', 0, 0, 0)",
        )
        db.assertRejected(
            "INSERT OR REPLACE INTO cluster_summary (cluster_id, checked_at, server_version, failed, warnings, partial) " +
                "VALUES ('lab', 1, 'v1', -1, 0, 0)",
        )
        db.assertRejected(
            "INSERT OR REPLACE INTO cluster_summary " +
                "(cluster_id, checked_at, server_version, nodes_ready, nodes_total, failed, warnings, partial) " +
                "VALUES ('lab', 1, 'v1', 4, 3, 0, 0, 0)",
        )
    }

    /** The released 0.1 apps have schema 1 on the phone: the update must add the table and keep every cluster. */
    @Test
    fun `a database of version 1 migrates and keeps its clusters`() = runTest {
        val file = Files.createTempFile("pock8s-v1-", ".db")
        try {
            Files.copy(Path.of("src/commonMain/sqldelight/databases/1.db"), file, StandardCopyOption.REPLACE_EXISTING)
            val driver = JdbcSqliteDriver("jdbc:sqlite:$file", Properties().apply { setProperty("foreign_keys", "true") })
            driver.use {
                val old = Pock8sDatabase(driver)
                TestDatabase.insertReleasedCluster(driver)

                Pock8sDatabase.Schema.migrate(driver, 1, Pock8sDatabase.Schema.version)

                val migrated = SqlClusterSummaryStore(old, EmptyCoroutineContext)
                migrated.save(lab.id, known)
                assertEquals(mapOf(lab.id to known), migrated.observeAll().first())
                assertEquals(listOf(lab), SqlClusterRepository(old, EmptyCoroutineContext).observeAll().first())
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
