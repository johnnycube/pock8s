package io.github.johnnycube.pock8s.app.platform

import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking

/** Starts forwards into a given registry, through the real gate with a fake port, on a lab cluster that needs no sheet. */
class ForwardRig(forwards: PortForwards) {
    val lab: ClusterId = ClusterId("lab")
    private val sessions = FakeClusterSessions()
    private val authority = TestWriteAuthority(
        sha256 = FakeSha256,
        clusters = FakeClusterRepository(listOf(Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN))),
    )
    private val gate = authority.writeGate(authority.clusters, sessions, FakeActionLogStore(), TestTime(), SequentialIds())
    private val start = StartPortForward(gate, forwards)

    /** Forwards [pod] port 8080 and returns how the start ended. */
    fun start(pod: ObjectRef = ObjectRef(GroupKind.POD, "shop", "api-1")): PortForwardStart = runBlocking {
        start(lab, PortForwardTarget(pod, 8080), Confirmation.Implicit()).last()
    }

    /** Forwards [pod] port 8080 and returns the forward's id once it listens. */
    fun forward(pod: ObjectRef = ObjectRef(GroupKind.POD, "shop", "api-1")): String = (start(pod) as PortForwardStart.Active).id
}
