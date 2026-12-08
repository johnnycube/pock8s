package io.github.johnnycube.pock8s.data.db

import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

class SchemaTest {
    private val db = TestDatabase(EmptyCoroutineContext)

    @Test
    fun `foreign keys and secure delete are on for the connection`() = runTest {
        assertEquals(1, db.pragma("foreign_keys"))
        assertEquals(1, db.pragma("secure_delete"))
    }

    @Test
    fun `the schema has every table of v0_1, the summaries and login redirect of v0_2, the action log of v0_3 and nothing that holds credentials`() {
        assertEquals(
            listOf(
                "action_log", "cluster", "cluster_nav_state", "cluster_recent", "cluster_summary", "favourite", "global_favourite", "global_recent",
                "http_cache", "identity", "identity_server_binding", "list_prefs", "recent", "security_log", "selection",
            ),
            db.tables(),
        )
        assertEquals(4, Pock8sDatabase.Schema.version)
    }

    @Test
    fun `the selection table holds one row at most`() {
        db.exec("INSERT INTO selection (id) VALUES (1)")
        db.assertRejected("INSERT INTO selection (id) VALUES (2)")
    }
}
