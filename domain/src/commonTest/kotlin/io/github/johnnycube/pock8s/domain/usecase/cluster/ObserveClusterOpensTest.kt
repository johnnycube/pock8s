package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import io.github.johnnycube.pock8s.domain.session.ClusterOpenRequests
import io.github.johnnycube.pock8s.domain.testing.FakeTimeToAct
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ObserveClusterOpensTest {
    @Test
    fun movesWithEveryArrivalLockAndUnlock() = runTest {
        val time = TestTime()
        val requests = ClusterOpenRequests(time, FakeTimeToAct())
        val observe = ObserveClusterOpens(requests)
        val start = observe().first()
        assertTrue(start.locked)
        requests.unlocked()
        val unlocked = observe().first()
        assertFalse(unlocked.locked)
        requests.offer(OpenClusterRequest.of(listOf("https://a.example")), inFront = true)
        assertNotEquals(unlocked, observe().first())
        requests.lockBegan(time.markNow())
        assertTrue(observe().first().locked)
    }
}
