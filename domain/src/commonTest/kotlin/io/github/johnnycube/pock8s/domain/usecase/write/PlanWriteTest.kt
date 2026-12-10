package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class PlanWriteTest {
    private val time = TestTimeSource()
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    // One repository for the plan and the guard, as in the app's graph: the guard decides from its own.
    private val authority = TestWriteAuthority(time, sha256 = FakeSha256, clusters = FakeClusterRepository(listOf(prod, lab)))
    private val window = authority.window
    private val plan = PlanWrite(authority.clusters, authority.guard)
    private val deleteNamespace = ActionRequest(ActionVerb.DELETE, GroupKind.NAMESPACE, null, listOf("shop"))

    @Test
    fun aProductionClusterNeedsItsWindowFirst() = runTest {
        assertEquals(WritePlan.NeedsWriteWindow(prod.profile), plan(prod.id, deleteNamespace))
    }

    @Test
    fun theStoredProfileDecidesTheFriction() = runTest {
        assertEquals(
            WritePlan.Ready(
                lab.profile,
                deleteNamespace,
                RiskTier.T3_DESTRUCTIVE_WIDE,
                Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "shop", showOwnedObjectCounts = false),
                5.seconds,
            ),
            plan(lab.id, deleteNamespace),
        )
    }

    @Test
    fun unknownClustersAndNamelessWritesAreNotPlanned() = runTest {
        assertEquals(WritePlan.Failed(KubeFailure.UnknownCluster(ClusterId("gone"))), plan(ClusterId("gone"), deleteNamespace))
        assertIs<WritePlan.Refused>(plan(lab.id, deleteNamespace.revised(names = emptyList())))
    }
}
