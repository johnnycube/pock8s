package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GroupKindTest {
    @Test
    fun coreGroupIsNormalised() {
        assertEquals(GroupKind("", "Secret"), GroupKind("core", "Secret"))
        assertEquals(GroupKind("", "Secret").hashCode(), GroupKind(" Core ", "Secret").hashCode())
        assertTrue(GroupKind("core", "Pod").isCore)
        assertEquals("", GroupKind("core", "Pod").group)
        assertNotEquals(GroupKind("", "Secret"), GroupKind("", "secret"))
    }

    @Test
    fun readsTheGroupFromAnApiVersion() {
        assertEquals(GroupKind.POD, GroupKind.fromApiVersion("v1", "Pod"))
        assertEquals(GroupKind("apps", "Deployment"), GroupKind.fromApiVersion("apps/v1", "Deployment"))
        assertEquals("Deployment.apps", GroupKind("apps", "Deployment").toString())
        assertEquals("Pod", GroupKind.POD.toString())
    }
}

class RiskClassifierTest {
    private val deployment = GroupKind("apps", "Deployment")

    private fun request(
        verb: ActionVerb,
        target: GroupKind = deployment,
        namespace: String? = "shop",
        names: List<String> = listOf("api"),
        owned: Boolean = false,
        finalizers: Boolean = false,
        replicas: Int? = null,
        subresource: String? = null,
        minimumTier: RiskTier = RiskTier.T0_READ,
    ) = if (verb == ActionVerb.DELETE && names.size == 1) {
        readDelete(target, namespace, names.single(), controller = if (owned) GroupKind.REPLICA_SET else null, finalizers = finalizers)
            .revised(minimumTier = minimumTier)
    } else {
        ActionRequest(
            verb = verb,
            target = target,
            namespace = namespace,
            names = names,
            subresource = subresource,
            replicas = replicas,
            minimumTier = minimumTier,
        )
    }

    private fun tier(request: ActionRequest, production: Boolean = false) = RiskClassifier.classify(request, production)

    @Test
    fun readsAndReversibleActions() {
        assertEquals(RiskTier.T0_READ, tier(request(ActionVerb.LOGS)))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 3)))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.EXEC, GroupKind.POD)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.RESTART, names = listOf("a", "b"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.APPLY, GroupKind("", "ConfigMap"))))
        val clusterRole = GroupKind("rbac.authorization.k8s.io", "ClusterRole")
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.APPLY, clusterRole, null)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DRAIN, GroupKind("", "Node"), null)))
    }

    /** A shell can change anything in the container: the highest tier on production, a reversible write elsewhere (M5-3). */
    @Test
    fun execIsTheHighestTierOnProduction() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.EXEC, GroupKind.POD), production = true))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.EXEC, GroupKind.POD)))
        val relaxed = RiskClassifier.classify(request(ActionVerb.EXEC, GroupKind.POD), production = true, execCountsAsWrite = false)
        assertEquals(RiskTier.T0_READ, relaxed)
    }

    /** A forward lets every app on the device reach the pod's port: the tier of a shell (M5-4). */
    @Test
    fun portForwardIsTheHighestTierOnProduction() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PORT_FORWARD, GroupKind.POD), production = true))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.PORT_FORWARD, GroupKind.POD)))
        val relaxed = RiskClassifier.classify(request(ActionVerb.PORT_FORWARD, GroupKind.POD), production = true, execCountsAsWrite = false)
        assertEquals(RiskTier.T0_READ, relaxed)
    }

    @Test
    fun scaleToZeroOnProductionAsksForTheName() {
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 0)))
        // A production service at zero is down: typed, as a wide delete (M4-2 review L3).
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.SCALE, replicas = 0), production = true))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 2), production = true))
        // A scale that does not say to what could be to zero.
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.SCALE, replicas = null), production = true))
    }

    /** M4-2 review M5: a CNPG Cluster's scale is its database instances; only the reviewed workload kinds scale at T1. */
    @Test
    fun aScaleOfAKindOutsideTheReviewedWorkloadsIsAtLeastT2() {
        val cnpg = GroupKind("postgresql.cnpg.io", "Cluster")
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.SCALE, cnpg, replicas = 3, subresource = "scale")))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.SCALE, cnpg, replicas = 0), production = true))
        for (kind in listOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.REPLICA_SET)) {
            assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, kind, replicas = 3)), "$kind")
        }
    }

    @Test
    fun onlyTheAllowListedDeletesAreSmall() {
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = true)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind("core", "Pod"), owned = true)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind("batch", "Job"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind("", "Event"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind("events.k8s.io", "Event"))))

        // A bare pod is gone for good: nothing recreates it.
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = false)))
        // Kinds the old deny-list missed are wide now, because the list is an allow-list.
        for (kind in listOf(GroupKind("", "Secret"), GroupKind("", "ConfigMap"), GroupKind("", "Service"), deployment)) {
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, kind)), "$kind")
        }
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind("example.com", "Widget"))))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind("", "Namespace"), null)))
    }

    @Test
    fun finalizersAndBulkMakeEveryDeleteWide() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = true, finalizers = true)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind("batch", "Job"), finalizers = true)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = true, names = listOf("a", "b"))))
        // A delete without a named object is a collection delete.
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = true, names = emptyList())))
    }

    /** M4-2 review M2: only the facts the domain read lower a delete; a request that does not carry them is wide. */
    @Test
    fun aDeleteWithoutTheFactsTheDomainReadIsWide() {
        val pod = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf("api-1"))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(pod))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET)))
        val job = ActionRequest(ActionVerb.DELETE, GroupKind.JOB, "shop", listOf("migrate"))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(job))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(readDelete(GroupKind.JOB, "shop", "migrate")))
        // Read for another object: the facts do not travel with a copy.
        val moved = readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET).revised(names = listOf("bare"))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(moved))
    }

    /**
     * M4-2 review M1: a controller is no promise of a replacement. A KubeVirt launcher, a Job's, a Spark driver's or a
     * database operator's pod may not come back as it was; a Node's mirror pod is left out as well.
     */
    @Test
    fun onlyAPodOfAReplicaSetStatefulSetOrDaemonSetIsASmallDelete() {
        for (controller in listOf(GroupKind.REPLICA_SET, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)) {
            assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(readDelete(GroupKind.POD, "shop", "p", controller = controller)), "$controller")
        }
        val others = listOf(
            GroupKind("kubevirt.io", "VirtualMachineInstance"), GroupKind.JOB, GroupKind.NODE, GroupKind("argoproj.io", "Workflow"),
            GroupKind("tekton.dev", "TaskRun"), GroupKind("sparkoperator.k8s.io", "SparkApplication"),
            GroupKind("postgresql.cnpg.io", "Cluster"), GroupKind("", "ReplicationController"),
        )
        for (controller in others) {
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(readDelete(GroupKind.POD, "vms", "p", controller = controller)), "$controller")
        }
    }

    @Test
    fun aPatchIsNeverLessThanT2AndWideOnAKindNobodyLookedAt() {
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH, subresource = "status")))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH, names = listOf("a", "b"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH, GroupKind.NODE, namespace = null)))
        val role = GroupKind("rbac.authorization.k8s.io", "Role")
        val unlooked = listOf(GroupKind("example.com", "Widget"), GroupKind.SECRET, GroupKind.NAMESPACE, role)
        for (kind in unlooked) {
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PATCH, kind)), "$kind")
        }
    }

    @Test
    fun descriptorVerbs() {
        val widget = GroupKind("example.com", "Widget")
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PATCH, widget)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.CREATE, widget, names = emptyList())))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.CREATE, widget, namespace = null)))
    }

    @Test
    fun aFloorRaisesButNeverLowers() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PATCH, minimumTier = RiskTier.T3_DESTRUCTIVE_WIDE)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, minimumTier = RiskTier.T1_REVERSIBLE)))
    }

    @Test
    fun theBodyNeverShowsUpInLogs() {
        val apply = request(ActionVerb.APPLY).revised(body = """{"data":{"password":"hunter2"}}""")
        assertTrue("hunter2" !in apply.toString())
    }
}
