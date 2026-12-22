package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveSessionRenewalsTest {
    @Test
    fun movesWithARenewalOfTheClusterAndALockOrUnlockOnly() = runTest(UnconfinedTestDispatcher()) {
        val sessions = FakeClusterSessions()
        val a = ClusterId("a")
        val renewals = mutableListOf<SessionRenewal>()
        val job = ObserveSessionRenewals(sessions)(a).onEach { renewals += it }.launchIn(backgroundScope)
        assertEquals(emptyList(), renewals, "not at the start")
        sessions.renew(listOf(ClusterId("b")), resolved = true)
        assertEquals(emptyList(), renewals, "another cluster's renewal")
        sessions.renew(listOf(a))
        assertEquals(listOf(SessionRenewal(resolved = false)), renewals, "changed connection settings")
        sessions.disposeAll()
        sessions.resume()
        sessions.renew(listOf(a), resolved = true)
        assertEquals(listOf(false, false, false, true), renewals.map { it.resolved }, "a lock, an unlock, then a pin")
        job.cancel()
    }
}
