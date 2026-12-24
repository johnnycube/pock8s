package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSettingsRead
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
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
 * 0.5 (schema version 5 to 6), a chosen Prometheus Service the change to the settings document (schema version 7 to 8);
 * `verifyMigrations` checks the schema.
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
     * Migration 5: the rows of the action log stay as written, without an origin; a pack's action writes its origin
     * from then on, and the log is as append-only as before.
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
     * Every cluster looks for its Prometheus itself from now on; only a Service the user chose stays, as the custom endpoint.
     * It is still there after the first change, which goes through the document the migration wrote.
     */
    @Test
    fun `a chosen Service becomes the custom endpoint and every other cluster starts automatic`() = runTest {
        val dir = Files.createTempDirectory("pock8s-migration7").toFile()
        val file = File(dir, "v7.db")
        File("src/commonMain/sqldelight/databases/7.db").copyTo(file)
        // As the app opens it: foreign keys on for every connection, so the settings go with their cluster.
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties().apply { setProperty("foreign_keys", "true") })
        try {
            for (id in listOf("chosen", "undecided", "off", "edited")) TestDatabase.insertReleasedCluster(driver, id = id)
            driver.execute(null, "INSERT INTO prometheus_source VALUES ('chosen', 'monitoring', 'prometheus', 'web')", 0)
            driver.execute(null, "INSERT INTO prometheus_source VALUES ('undecided', NULL, NULL, NULL)", 0)
            driver.execute(null, "INSERT INTO prometheus_source VALUES ('edited', 'a\",\"b', 'prometheus', 'web')", 0)
            Pock8sDatabase.Schema.migrate(driver, 7, Pock8sDatabase.Schema.version)
            val database = Pock8sDatabase(driver)
            val store = SqlClusterSettingsStore(database, EmptyCoroutineContext)
            suspend fun of(id: String) = store.observe(ClusterId(id)).first()
            val endpoint = PrometheusEndpoint("monitoring", "prometheus", "web")
            assertEquals(PrometheusSetting(PrometheusMode.CUSTOM, endpoint), of("chosen").settings.prometheus)
            for (id in listOf("undecided", "off", "edited")) assertEquals(ClusterSettingsRead(), of(id), id)

            val chosen = ClusterId("chosen")
            store.update(chosen) { it.copy(prometheus = it.prometheus.copy(mode = PrometheusMode.OFF)) }
            assertEquals(PrometheusSetting(PrometheusMode.OFF, endpoint), of("chosen").settings.prometheus)
            SqlClusterRepository(database, EmptyCoroutineContext).remove(chosen)
            assertEquals(null, database.clusterSettingsQueries.selectClusterSettings("chosen").executeAsOneOrNull())
            assertFailsWith<Exception> { driver.execute(null, "SELECT * FROM prometheus_source", 0) }
        } finally {
            driver.close()
            dir.deleteRecursively()
        }
    }
}
