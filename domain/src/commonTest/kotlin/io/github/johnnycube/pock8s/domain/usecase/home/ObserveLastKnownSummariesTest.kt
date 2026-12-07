package io.github.johnnycube.pock8s.domain.usecase.home

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSummaryStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveLastKnownSummariesTest {
    private val lab = Fixtures.cluster()
    private val prod = Fixtures.cluster(id = "prod", name = "prod", code = "PRD")
    private val clusters = FakeClusterRepository(listOf(lab, prod))

    @Test
    fun lastKnownSummariesAreThoseOfClustersThatStillExist() = runTest {
        val known = LastKnownSummary(Fixtures.Now, "v1.34.2", NodeCount(3, 3), failed = 2, warnings = 5)
        val store = FakeClusterSummaryStore(mapOf(lab.id to known, ClusterId("gone") to known))
        assertEquals(mapOf(lab.id to known), ObserveLastKnownSummaries(store, clusters)().first())
    }
}
