package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertFailsWith

/** One in-memory database per test with every adapter on it, plus raw SQL helpers for checks the ports cannot see. */
class TestDatabase(val context: CoroutineContext) {
    val driver: SqlDriver = JvmDatabases.inMemory()
    val database: Pock8sDatabase = Pock8sDatabase(driver)

    fun rows(table: String): Long = driver.executeQuery(
        identifier = null,
        sql = "SELECT count(*) FROM $table",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0)!! else 0L) },
        parameters = 0,
    ).value

    fun exec(sql: String) {
        driver.execute(null, sql, 0)
    }

    /** Every table of the schema, read from sqlite_master so a new table cannot be forgotten by the removal test. */
    fun tables(): List<String> = driver.executeQuery(
        identifier = null,
        sql = "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
        mapper = { cursor ->
            QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0)!!) })
        },
        parameters = 0,
    ).value

    fun pragma(name: String): Long = driver.executeQuery(
        identifier = null,
        sql = "PRAGMA $name",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0)!! else -1L) },
        parameters = 0,
    ).value

    fun assertRejected(sql: String) {
        assertFailsWith<Exception>(sql) { exec(sql) }
    }

    companion object {
        /**
         * The row a released app wrote for `Fixtures.cluster(id, auth = ...)`: only the columns of schema 1, so it fits
         * every older schema the migration tests start from, where today's upsert would name columns they lack.
         */
        fun insertReleasedCluster(driver: SqlDriver, id: String = "lab", identity: String? = null) {
            val auth = if (identity == null) "'TOKEN', 'cluster/$id/token', NULL" else "'OIDC', NULL, '$identity'"
            driver.execute(
                null,
                "INSERT INTO cluster (id, name, code, environment, write_policy, server_scheme, server_host, server_port, " +
                    "server_base_path, tls_mode, auth_type, vault_ref, identity_id, added_at, pinned) VALUES ('$id', 'homelab', " +
                    "'LAB', 'LAB', 'WRITE_WINDOW', 'HTTPS', 'lab.example.com', 6443, '', 'VERIFIED', $auth, " +
                    "${Codecs.nanos(Fixtures.Now)}, 0)",
                0,
            )
        }
    }
}
