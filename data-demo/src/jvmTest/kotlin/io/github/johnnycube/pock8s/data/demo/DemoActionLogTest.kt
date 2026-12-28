package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Instant

class DemoActionLogTest {
    private val real = FakeActionLogStore()
    private val log = DemoActionLog(real)

    private fun entry(cluster: ClusterId, outcome: ActionOutcome = ActionOutcome.STARTED) = ActionLogEntry(
        at = Instant.fromEpochSeconds(1_796_000_000),
        attempt = "a1",
        cluster = cluster,
        clusterCode = "DEMO",
        clusterName = "demo",
        environment = Environment.PRODUCTION,
        identity = "demo-user",
        verb = ActionVerb.SCALE,
        target = GroupKind.DEPLOYMENT,
        namespace = "shop",
        names = listOf("web"),
        subresource = "scale",
        tier = RiskTier.T2_DESTRUCTIVE_SMALL,
        dryRun = false,
        outcome = outcome,
    )

    /** Whatever else a row says, and however an attempt ended. */
    @Test
    fun noRowOfTheDemoIsKept() = runTest {
        for (outcome in ActionOutcome.entries) log.append(entry(ClusterId.DEMO, outcome))
        assertEquals(emptyList(), log.all())
        assertEquals(0, log.observeCount().first())
    }

    /** A real cluster with the demo's name and code, or an id that only looks like the demo's, keeps every row. */
    @Test
    fun everyOtherRowIsPassedOnAsItIs() = runTest {
        val rows = listOf("8c1f7a52", "demo", "Demo-cluster", "demo-cluster ").map { entry(ClusterId(it)) }
        rows.forEach { log.append(it) }
        assertEquals(rows, real.entries)
        assertEquals(rows, log.all())
        assertEquals(4, log.observeCount().first())
    }

    /** A method the log does not write out would reach the store unseen, and the compiler would not ask. */
    @Test
    fun everyMethodOfTheStoreIsWrittenOut() {
        val source = File("src/commonMain/kotlin/io/github/johnnycube/pock8s/data/demo/DemoActionLog.kt").readText()
        assertFalse(Regex("""ActionLogStore\s+by\b""").containsMatchIn(source))
    }

    /** The gate sends nothing when the log cannot take a row, so a failure of the store must reach it. */
    @Test
    fun aFailureOfTheStoreIsNotHidden() = runTest {
        real.failing = true
        assertFailsWith<IllegalStateException> { log.append(entry(ClusterId("8c1f7a52"))) }
        log.append(entry(ClusterId.DEMO))
    }
}
