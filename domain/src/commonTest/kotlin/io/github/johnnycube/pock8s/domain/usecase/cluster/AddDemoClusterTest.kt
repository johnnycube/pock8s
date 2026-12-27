package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

class AddDemoClusterTest {
    private val time = TestTime()
    private val clusters = FakeClusterRepository(listOf(Fixtures.cluster()))

    private fun add(repository: ClusterRepository = clusters) =
        AddDemoCluster(repository, { Fixtures.cluster(id = ClusterId.DEMO.value, name = "demo", code = "DEMO").copy(addedAt = it) }, time)

    @Test
    fun theDemoIsAddedBesideTheOthersWithTheTimeOfTheTap() = runTest {
        assertEquals(Outcome.Success(ClusterId.DEMO), add()())
        assertEquals(setOf("lab", "demo-cluster"), clusters.clusters.value.keys.map { it.value }.toSet())
        assertEquals(time.now(), clusters.find(ClusterId.DEMO)?.addedAt)
    }

    @Test
    fun aDemoThatIsThereStaysAsItIs() = runTest {
        add()()
        val first = clusters.find(ClusterId.DEMO)
        time.advanceBy(1.days)
        assertEquals(Outcome.Success(ClusterId.DEMO), add()())
        assertEquals(first, clusters.find(ClusterId.DEMO))
    }

    @Test
    fun aRowThatIsNotStoredIsAFailureWithoutItsText() = runTest {
        val failing = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) = throw IllegalStateException("row: ${config.endpoint}")
        }
        assertEquals(KubeFailure.LocalData(saving = true), add(failing)().failureOrNull())
    }

    /** A screen that is gone gets no answer, also not a failure. */
    @Test
    fun aCancelledCallerIsCancelled() = runTest {
        val waiting = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) = CompletableDeferred<Unit>().await()
        }
        val adding = async { add(waiting)() }
        runCurrent()
        adding.cancel()
        runCurrent()
        assertTrue(adding.isCancelled)
    }

    /** The id alone says that it is the demo: a cluster of the same name and server under another id is a real one. */
    @Test
    fun onlyTheIdMakesTheDemo() {
        assertTrue(ClusterId.DEMO.isDemo && ClusterId("demo-cluster").isDemo)
        listOf("demo", "Demo-cluster", "demo-cluster ", "").forEach { assertFalse(ClusterId(it).isDemo, it) }
    }
}
