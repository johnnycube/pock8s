package io.github.johnnycube.pock8s.domain.usecase.write

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class ObserveActionLogSizeTest {
    private val entry = ActionLogEntry(
        Instant.parse("2026-12-08T09:30:00Z"), "a-1", ClusterId("lab"), "LAB", "homelab", Environment.LAB, null, ActionVerb.SCALE,
        GroupKind.DEPLOYMENT, "shop", listOf("api"), "scale", RiskTier.T1_REVERSIBLE, dryRun = false, outcome = ActionOutcome.SUCCEEDED,
    )

    @Test
    fun theSizeFollowsTheLog() = runTest {
        val log = FakeActionLogStore()
        ObserveActionLogSize(log)().test {
            assertEquals(0L, awaitItem())
            log.append(entry)
            assertEquals(1L, awaitItem())
        }
    }
}
