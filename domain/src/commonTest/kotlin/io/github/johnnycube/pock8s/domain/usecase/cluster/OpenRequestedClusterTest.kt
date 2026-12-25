package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.ClusterOpenMatch
import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import io.github.johnnycube.pock8s.domain.session.ClusterOpenRequests
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeTimeToAct
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class OpenRequestedClusterTest {
    private val time = TestTime()
    private val requests = ClusterOpenRequests(time, FakeTimeToAct())
    private val lab = Fixtures.cluster()
    private val open = OpenRequestedCluster(requests, FindClustersByServer(FakeClusterRepository(listOf(lab))))

    private fun offer(server: String) = requests.offer(OpenClusterRequest.of(listOf(server)), inFront = false)

    @Test
    fun takesTheWaitingRequestOnceAfterTheUnlock() = runTest {
        offer("https://lab.example.com:6443")
        assertNull(open(), "locked")
        requests.unlocked()
        assertEquals(ClusterOpenAnswer(ClusterOpenMatch.One(lab), askFirst = false), open())
        assertNull(open(), "taken")
    }

    @Test
    fun asksFirstWhenTheUserIsInTheApp() = runTest {
        requests.unlocked()
        offer("https://lab.example.com:6443")
        assertEquals(ClusterOpenAnswer(ClusterOpenMatch.One(lab), askFirst = true), open())
    }

    @Test
    fun aRequestPastItsMinuteIsGone() = runTest {
        offer("https://lab.example.com:6443")
        time.advanceBy(61.seconds)
        requests.unlocked()
        assertNull(open())
    }

    @Test
    fun noneIsAnAnswerToo() = runTest {
        requests.unlocked()
        offer("https://elsewhere.example")
        val servers = OpenClusterRequest.of(listOf("https://elsewhere.example")).servers
        assertEquals(ClusterOpenAnswer(ClusterOpenMatch.None(servers), askFirst = true), open())
    }
}
