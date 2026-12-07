package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PinClusterTest {
    private val lab = Fixtures.cluster()
    private val prod = Fixtures.cluster(id = "prod", name = "prod", code = "PRD")
    private val clusters = FakeClusterRepository(listOf(lab, prod))

    @Test
    fun pinningChangesNothingButThePinAndSortsTheClusterFirst() = runTest {
        val pin = PinCluster(clusters)
        assertEquals(listOf("homelab", "prod"), clusters.observeAll().first().map { it.name })

        assertEquals(Outcome.Success(Unit), pin(prod.id, pinned = true))

        assertEquals(prod.copy(pinned = true), clusters.find(prod.id))
        assertEquals(listOf("prod", "homelab"), clusters.observeAll().first().map { it.name })
        pin(prod.id, pinned = false)
        assertEquals(prod, clusters.find(prod.id))
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(ClusterId("gone"))), pin(ClusterId("gone"), pinned = true))
    }
}
