package io.github.johnnycube.pock8s.domain.usecase.metrics

import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.UsageCapacity
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UsageCapacitiesTest {
    private fun container(requests: FieldNode.Fields? = null, limits: FieldNode.Fields? = null) = fields(
        "name" to text("c"),
        "resources" to FieldNode.Fields(listOfNotNull(requests?.let { Field("requests", it) }, limits?.let { Field("limits", it) })),
    )

    private fun pod(vararg containers: FieldNode.Fields) = ObjectDetail(
        ref = ObjectRef(GroupKind.POD, "shop", "api"),
        uid = "u",
        resourceVersion = "1",
        content = fields("spec" to fields("containers" to FieldNode.Items(containers.toList()))),
    )

    @Test
    fun aNodeIsMeasuredAgainstItsAllocatable() {
        val node = ObjectDetail(
            ref = ObjectRef(GroupKind.NODE, null, "n1"),
            uid = "u",
            resourceVersion = "1",
            content = fields("status" to fields("allocatable" to fields("cpu" to text("4"), "memory" to text("8131088Ki")))),
        )
        assertEquals(UsageCapacity(cpuAllocatable = 4_000_000_000, memoryAllocatable = 8_131_088L * 1024), UsageCapacities.of(node))
        assertEquals(UsageTarget.Node("n1"), UsageCapacities.targetOf(node))
    }

    @Test
    fun aPodsRequestsAreSummedAndALimitIsKnownOnlyWhenEveryContainerHasOne() {
        val shown = UsageCapacities.of(
            pod(
                container(fields("cpu" to text("100m"), "memory" to text("64Mi")), fields("cpu" to text("500m"))),
                container(fields("cpu" to text("50m")), fields("cpu" to text("1"), "memory" to text("128Mi"))),
            ),
        )
        assertEquals(150_000_000, shown.cpuRequest)
        assertEquals(1_500_000_000, shown.cpuLimit)
        assertEquals(64L * 1024 * 1024, shown.memoryRequest)
        assertNull(shown.memoryLimit, "one container may use the whole node")
        assertEquals(UsageCapacity.Unknown, UsageCapacities.of(pod(container())))
    }

    @Test
    fun aWorkloadIsMeasuredPerPodTimesItsPodsAndSelectsThemBySpecSelector() {
        val deployment = Fixtures.deploymentDetail()
        val target = UsageCapacities.targetOf(deployment)
        assertEquals(UsageTarget.Workload(deployment.ref, "app=api,tier in (web)"), target)
        val withRequests = deployment.copy(
            content = fields(
                "spec" to fields(
                    "selector" to fields("matchLabels" to fields("app" to text("api"))),
                    "template" to
                        fields("spec" to fields("containers" to FieldNode.Items(listOf(container(fields("cpu" to text("100m"))))))),
                ),
            ),
        )
        assertEquals(300_000_000, UsageCapacities.of(withRequests, pods = 3).cpuRequest)
        assertEquals(UsageCapacity.Unknown, UsageCapacities.of(withRequests, pods = null))
    }

    @Test
    fun aCapacityThatDoesNotFitALongIsUnknownNotNegative() {
        val big = pod(container(limits = fields("memory" to text("5Ei"))), container(limits = fields("memory" to text("5Ei"))))
        assertNull(UsageCapacities.of(big).memoryLimit, "two 5Ei limits")
        val deployment = Fixtures.deploymentDetail().copy(
            content = fields(
                "spec" to fields(
                    "template" to fields(
                        "spec" to fields("containers" to FieldNode.Items(listOf(container(limits = fields("memory" to text("5Ei")))))),
                    ),
                ),
            ),
        )
        assertEquals(5L shl 60, UsageCapacities.of(deployment, pods = 1).memoryLimit)
        assertNull(UsageCapacities.of(deployment, pods = 3).memoryLimit, "5Ei times three pods")
    }

    @Test
    fun aKindWithoutUsageHasNoTarget() {
        assertNull(UsageCapacities.targetOf(Fixtures.serviceDetail()))
    }
}
