package io.github.johnnycube.pock8s.domain.usecase

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSession
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How cluster flows wait for an unlock and recover from a lock, a login or a consent without a retry. */
class SessionFlowsTest {
    private val sessions = FakeClusterSessions()
    private val lab = ClusterId("lab")
    private val loginRequired = KubeFailure.LoginRequired(IdentityId("i1"))

    /** The discovery state of the session the flow runs in, or the failure it shows. */
    private fun observe(): Flow<Any> = sessions.flowIn<Any>(lab, { it }) { session -> (session as FakeClusterSession).discovery.state }

    @Test
    fun aLockedVaultIsWaitedForNotShownAsAFailure() = runTest {
        sessions.disposeAll()
        observe().test {
            expectNoEvents()
            sessions.resume()
            assertEquals(DiscoveryState.Loading, awaitItem())
        }
    }

    @Test
    fun aLockAndUnlockReopensTheSessionWithoutAFailureInBetween() = runTest {
        observe().test {
            assertEquals(DiscoveryState.Loading, awaitItem())
            val first = sessions.session(lab)
            sessions.disposeAll()
            assertTrue(first.closed)
            expectNoEvents()
            sessions.resume()
            assertEquals(DiscoveryState.Loading, awaitItem())
            assertTrue(sessions.session(lab) !== first)
        }
    }

    @Test
    fun aGateFailureIsShownAndARenewalTriesAgain() = runTest {
        val consent = KubeFailure.ConsentRequired(IdentityId("i1"), Fixtures.endpoint().origin, 0)
        sessions.failures[lab] = consent
        observe().test {
            assertEquals(consent, awaitItem())
            sessions.failures.remove(lab)
            sessions.renew(listOf(lab))
            assertEquals(DiscoveryState.Loading, awaitItem())
        }
    }

    @Test
    fun aRenewalReplacesALiveSessionThatHoldsAStaleFailure() = runTest {
        val stale = sessions.session(lab)
        stale.discovery.state.value = DiscoveryState.Failed(loginRequired)
        observe().test {
            assertEquals(DiscoveryState.Failed(loginRequired), awaitItem())
            sessions.renew(listOf(lab))
            assertEquals(DiscoveryState.Loading, awaitItem())
            assertTrue(stale.closed)
        }
    }

    @Test
    fun anotherClustersRenewalLeavesThisOneAlone() = runTest {
        observe().test {
            assertEquals(DiscoveryState.Loading, awaitItem())
            sessions.renew(listOf(ClusterId("other")))
            expectNoEvents()
            assertEquals(1, sessions.opened.count { it == lab })
        }
    }

    @Test
    fun anEvictionIsShownNotFrozen() = runTest {
        observe().test {
            assertEquals(DiscoveryState.Loading, awaitItem())
            sessions.dispose(lab)
            assertEquals(KubeFailure.SessionClosed, awaitItem())
        }
    }
}
