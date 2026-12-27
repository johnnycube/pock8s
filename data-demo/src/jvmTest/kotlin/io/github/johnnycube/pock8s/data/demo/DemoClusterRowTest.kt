package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.data.db.JvmDatabases
import io.github.johnnycube.pock8s.data.db.Pock8sDatabase
import io.github.johnnycube.pock8s.data.db.SqlClusterRepository
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterRules
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DemoClusterRowTest {
    private val time = TestTime()

    /** The schema checks the server, the trust and the login of every row; the demo's passes as it is, without a weaker check. */
    @Test
    fun theDatabaseTakesTheRowAndGivesItBackUnchanged() = runTest {
        val clusters = SqlClusterRepository(Pock8sDatabase(JvmDatabases.inMemory()), StandardTestDispatcher(testScheduler))
        val row = DemoClusterRow()
        assertEquals(Outcome.Success(ClusterId.DEMO), AddDemoCluster(clusters, row, time)())
        assertEquals(listOf(row.addedAt(time.now())), clusters.observeAll().first())
        clusters.remove(ClusterId.DEMO)
        assertEquals(emptyList(), clusters.observeAll().first())
    }

    @Test
    fun theRowIsAValidProductionClusterThatNamesNothingReal() {
        val row = DemoClusterRow().addedAt(time.now())
        assertEquals(emptyList(), ClusterRules.violations(row))
        assertEquals("demo.pock8s.invalid", row.endpoint.server.origin.host)
        assertEquals(AuthRef.Anonymous, row.auth, "no credential, so no vault entry")
        assertEquals(Environment.PRODUCTION, row.profile.environment)
        assertEquals(WritePolicy.WRITE_WINDOW, row.profile.writePolicy)
        assertEquals("shop", row.defaultNamespace)
    }
}
