package io.github.johnnycube.pock8s.domain.usecase.write

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ObserveWriteWindowsTest {
    private val prod = ClusterId("prod")
    private val clusters = FakeClusterRepository(listOf(Fixtures.cluster(id = "prod")))

    @Test
    fun countsDownOnceASecondAndEndsWithTheWindow() = runTest {
        val verifier = FakeReauthProofVerifier()
        val authority = TestWriteAuthority(testScheduler.timeSource, verifier, clusters = clusters)
        val window = authority.window
        ObserveWriteWindows(window)().test {
            assertEquals(emptyMap(), awaitItem())
            authority.openWriteWindow(prod, verifier.issue(ReauthPurpose.OpenWriteWindow(prod)))
            assertEquals(mapOf(prod to 10.minutes), awaitItem())
            assertEquals(mapOf(prod to 10.minutes - 1.seconds), awaitItem())
            advanceTimeBy(10.minutes - 2.seconds)
            // Skip the seconds in between; the last one is 1 second, then the window is gone.
            var last = awaitItem()
            while (last.isNotEmpty()) last = awaitItem()
            assertEquals(emptyMap(), last)
            expectNoEvents()
        }
    }

    @Test
    fun aClosedWindowLeavesTheMapAtOnce() = runTest {
        val verifier = FakeReauthProofVerifier()
        val authority = TestWriteAuthority(testScheduler.timeSource, verifier, clusters = clusters)
        val window = authority.window
        ObserveWriteWindows(window)().test {
            awaitItem()
            authority.openWriteWindow(prod, verifier.issue(ReauthPurpose.OpenWriteWindow(prod)))
            awaitItem()
            window.closeAll()
            assertEquals(emptyMap(), awaitItem())
        }
    }
}
