package io.github.johnnycube.pock8s.domain.usecase.access

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveAccessChangesTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val observe = ObserveAccessChanges(sessions)

    @Test
    fun saysOnceAtTheStartAndAfterEveryInvalidation() = runTest {
        sessions.open(cluster)
        val cache = sessions.session(cluster).accessCache
        observe(cluster).test {
            assertEquals(0, awaitItem())
            cache.invalidate("shop")
            assertEquals(1, awaitItem())
            cache.invalidateAll()
            assertEquals(2, awaitItem())
        }
    }

    @Test
    fun aClusterWithoutALiveSessionSaysNothingAndOpensNone() = runTest {
        observe(cluster).test { expectNoEvents() }
        assertEquals(emptyList(), sessions.live.value)
    }
}
