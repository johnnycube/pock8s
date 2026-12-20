package io.github.johnnycube.pock8s.data.db

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

class ActionLogTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val log = SqlActionLog(db.database, EmptyCoroutineContext)

    private val entry = ActionLogEntry(
        at = Fixtures.Now,
        attempt = "a-1",
        cluster = ClusterId("prod"),
        clusterCode = "PRD",
        clusterName = "prod-eu",
        environment = Environment.PRODUCTION,
        identity = "ada@example.com",
        verb = ActionVerb.DELETE,
        target = GroupKind.POD,
        namespace = "shop",
        names = listOf("api-1", "api-2"),
        subresource = null,
        tier = RiskTier.T3_DESTRUCTIVE_WIDE,
        dryRun = false,
        outcome = ActionOutcome.REFUSED,
        detail = "WINDOW_CLOSED",
    )

    @Test
    fun `an entry reads back as it was written`() = runTest {
        log.append(entry)
        val second = entry.copy(
            attempt = "a-2",
            names = emptyList(),
            namespace = null,
            identity = null,
            dryRun = true,
            outcome = ActionOutcome.SUCCEEDED,
            detail = null,
        )
        val started = entry.copy(attempt = "a-3", outcome = ActionOutcome.STARTED, detail = null)
        val unknown = entry.copy(attempt = "a-3", outcome = ActionOutcome.UNKNOWN, detail = "READ_TIMEOUT")
        log.append(second)
        log.append(started)
        log.append(unknown)
        assertEquals(listOf(entry, second, started, unknown), log.all())
    }

    @Test
    fun `entries outlive their cluster and cannot be changed`() = runTest {
        log.append(entry.copy(cluster = ClusterId("gone")))
        db.assertRejected("UPDATE action_log SET outcome = 'SUCCEEDED'")
        assertEquals(ActionOutcome.REFUSED, log.all().single().outcome)
    }

    @Test
    fun `only the newest entries beyond the retention are kept, oldest first`() = runTest {
        fill(SqlActionLog.RETENTION)
        repeat(3) { log.append(entry.copy(names = listOf("pod-$it"))) }
        val kept = log.all()
        assertEquals(SqlActionLog.RETENTION, kept.size)
        assertEquals("old-3", kept.first().names.single())
        assertEquals(listOf("pod-0", "pod-1", "pod-2"), kept.takeLast(3).map { it.names.single() })
    }

    @Test
    fun `none of the newest entries can be deleted`() = runTest {
        fill(10)
        db.assertRejected("DELETE FROM action_log")
        db.assertRejected("DELETE FROM action_log WHERE seq = (SELECT min(seq) FROM action_log)")
        assertEquals(10, log.all().size)
        fill(SqlActionLog.RETENTION)
        // The oldest ten now have 5000 newer rows: they may go, and nothing newer.
        db.exec("DELETE FROM action_log WHERE seq <= 10")
        db.assertRejected("DELETE FROM action_log WHERE seq = 11")
        assertEquals(SqlActionLog.RETENTION, log.all().size)
    }

    @Test
    fun `an entry without an attempt or with an unknown outcome is refused`() {
        db.assertRejected(row(attempt = "", outcome = "SUCCEEDED"))
        db.assertRejected(row(attempt = "a", outcome = "MAYBE"))
    }

    /** [count] rows named old-0, old-1, … in one statement: appending them one by one trims on every row. */
    private fun fill(count: Int) {
        db.exec(
            "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < ${count - 1}) " +
                "INSERT INTO action_log (at, attempt, cluster_id, cluster_code, cluster_name, environment, verb, target_group, " +
                "target_kind, names, tier, dry_run, outcome) SELECT 0, 'old-' || i, 'prod', 'PRD', 'prod-eu', 'PRODUCTION', 'DELETE', " +
                "'', 'Pod', 'old-' || i, 'T2_DESTRUCTIVE_SMALL', 0, 'SUCCEEDED' FROM n",
        )
    }

    private fun row(attempt: String, outcome: String) =
        "INSERT INTO action_log (at, attempt, cluster_id, cluster_code, cluster_name, environment, verb, target_group, target_kind, " +
            "names, " +
            "tier, dry_run, outcome) VALUES (0, '$attempt', 'x', 'X', 'x', 'LAB', 'DELETE', '', 'Pod', 'a', 'T2_DESTRUCTIVE_SMALL', 0, '$outcome')"

    @Test
    fun `the count follows every append`() = runTest {
        log.observeCount().test {
            assertEquals(0L, awaitItem())
            log.append(entry)
            assertEquals(1L, awaitItem())
        }
    }

    @Test
    fun `an unknown value reads as the strictest one`() = runTest {
        db.exec(
            "INSERT INTO action_log (at, attempt, cluster_id, cluster_code, cluster_name, environment, verb, target_group, target_kind, " +
                "names, tier, dry_run, outcome) VALUES (0, 'a', 'x', 'X', 'x', 'MOON', 'TELEPORT', '', 'Pod', 'a', 'T9', 0, 'FAILED')",
        )
        val read = log.all().single()
        assertEquals(Environment.PRODUCTION, read.environment)
        assertEquals(ActionVerb.DELETE, read.verb)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, read.tier)
    }
}
