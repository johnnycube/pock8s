package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Data written by 0.2 survives the migration to 0.3 (schema version 3 to 4), the action log of 0.4 the migration 5 of
 * 0.5 (schema version 5 to 6), the clusters of 0.5 the migration 6 of 0.6 (schema version 6 to 7); `verifyMigrations`
 * checks the schema.
 */
class MigrationTest {
    @Test
    fun `a cluster of 0_2 keeps exec and port-forward as writes and the action log starts empty and guarded`() = runTest {
        val dir = Files.createTempDirectory("pock8s-migration").toFile()
        val file = File(dir, "v3.db")
        File("src/commonMain/sqldelight/databases/3.db").copyTo(file)
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        try {
            TestDatabase.insertReleasedCluster(driver, id = "prod")
            Pock8sDatabase.Schema.migrate(driver, 3, Pock8sDatabase.Schema.version)
            val database = Pock8sDatabase(driver)
            val prod = SqlClusterRepository(database, EmptyCoroutineContext).find(ClusterId("prod"))
            assertEquals(true, prod?.profile?.execCountsAsWrite)
            val log = SqlActionLog(database, EmptyCoroutineContext)
            assertTrue(log.all().isEmpty())
            // The migrated table has the attempt, the STARTED and UNKNOWN outcomes and both triggers of a fresh install.
            val started = Fixtures.actionLogEntry(outcome = ActionOutcome.STARTED)
            val unknown = Fixtures.actionLogEntry(outcome = ActionOutcome.UNKNOWN).copy(detail = "READ_TIMEOUT")
            log.append(started)
            log.append(unknown)
            assertEquals(listOf(started, unknown), log.all())
            assertFailsWith<Exception> { driver.execute(null, "UPDATE action_log SET outcome = 'SUCCEEDED'", 0) }
            assertFailsWith<Exception> { driver.execute(null, "DELETE FROM action_log", 0) }
            assertEquals(listOf(started, unknown), log.all())
        } finally {
            driver.close()
            dir.deleteRecursively()
        }
    }

    /**
     * Migration 5 (0.5 step A4b): the rows of the action log stay as written, without an origin; a pack's action writes its
     * origin from then on, and the log is as append-only as before.
     */
    @Test
    fun `the action log of 0_4 keeps its rows and names a packs action from 0_5 on`() = runTest {
        val dir = Files.createTempDirectory("pock8s-migration5").toFile()
        val file = File(dir, "v5.db")
        File("src/commonMain/sqldelight/databases/5.db").copyTo(file)
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        try {
            // A row as 0.4 wrote it: the columns of version 5, no origin.
            driver.execute(
                null,
                """
                INSERT INTO action_log (at, attempt, cluster_id, cluster_code, cluster_name, environment, identity, verb,
                    target_group, target_kind, namespace, names, subresource, tier, dry_run, outcome, detail)
                VALUES (1, 'a-old', 'lab', 'LAB', 'homelab', 'LAB', 'ada', 'DELETE', '', 'Pod', 'shop', 'api-1', NULL,
                    'T2_DESTRUCTIVE_SMALL', 0, 'SUCCEEDED', NULL)
                """.trimIndent(),
                0,
            )
            Pock8sDatabase.Schema.migrate(driver, 5, Pock8sDatabase.Schema.version)
            val log = SqlActionLog(Pock8sDatabase(driver), EmptyCoroutineContext)
            val old = log.all().single()
            assertEquals("a-old", old.attempt)
            assertEquals(null, old.origin)

            val pack = Fixtures.actionLogEntry(outcome = ActionOutcome.SUCCEEDED).copy(origin = "flux pack: flux-kustomization/suspend")
            log.append(pack)
            assertEquals(listOf(null, "flux pack: flux-kustomization/suspend"), log.all().map { it.origin })
            assertEquals(pack, log.all().last())
            assertFailsWith<Exception> { driver.execute(null, "UPDATE action_log SET origin = 'forged'", 0) }
            assertFailsWith<Exception> { driver.execute(null, "DELETE FROM action_log", 0) }
            assertEquals(2, log.all().size)
        } finally {
            driver.close()
            dir.deleteRecursively()
        }
    }

    /**
     * Migration 6 (0.6 step A12): every cluster of 0.5 has the Prometheus charts off, the opt-in is stored from then on, and
     * it goes with its cluster.
     */
    @Test
    fun `the clusters of 0_5 start with the Prometheus charts off`() = runTest {
        val dir = Files.createTempDirectory("pock8s-migration6").toFile()
        val file = File(dir, "v6.db")
        File("src/commonMain/sqldelight/databases/6.db").copyTo(file)
        // As the app opens it: foreign keys on for every connection, so the setting goes with its cluster.
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties().apply { setProperty("foreign_keys", "true") })
        try {
            TestDatabase.insertReleasedCluster(driver, id = "prod")
            Pock8sDatabase.Schema.migrate(driver, 6, Pock8sDatabase.Schema.version)
            val database = Pock8sDatabase(driver)
            val store = SqlPrometheusSettingsStore(database, EmptyCoroutineContext)
            assertEquals(PrometheusSetting.Off, store.observe(ClusterId("prod")).first())
            val source = PrometheusSource("monitoring", "prometheus", "web")
            store.save(ClusterId("prod"), PrometheusSetting(true, source))
            assertEquals(PrometheusSetting(true, source), store.observe(ClusterId("prod")).first())
            SqlClusterRepository(database, EmptyCoroutineContext).remove(ClusterId("prod"))
            assertEquals(PrometheusSetting.Off, store.observe(ClusterId("prod")).first())
        } finally {
            driver.close()
            dir.deleteRecursively()
        }
    }
}
