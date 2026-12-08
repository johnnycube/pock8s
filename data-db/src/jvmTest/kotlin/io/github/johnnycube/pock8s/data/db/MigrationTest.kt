package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Data written by 0.2 survives the migration to 0.3 (schema version 3 to 4); `verifyMigrations` checks the schema. */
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
}
