package io.github.johnnycube.pock8s.domain.usecase.home

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveLiveClustersTest {
    @Test
    fun theClustersWithALiveSessionAndNoneAfterALockOrAGlance() = runTest {
        val sessions = FakeClusterSessions()
        ObserveLiveClusters(sessions)().test {
            assertEquals(emptySet(), awaitItem())
            sessions.open(ClusterId("a"))
            assertEquals(setOf(ClusterId("a")), awaitItem())
            sessions.glance(ClusterId("b")) { }
            sessions.open(ClusterId("c"))
            assertEquals(setOf(ClusterId("a"), ClusterId("c")), awaitItem())
            sessions.disposeAll()
            assertEquals(emptySet(), awaitItem())
        }
    }
}
